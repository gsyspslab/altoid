Sections

1. [1 Scope](#scope)
2. [2 Data sources](#sources)
3. [3 Architecture](#arch)
4. [4 Data model](#model)
5. [5 Components](#components)
6. [6 API and UI](#ui)
7. [7 Security and operations](#nfr)
8. [8 Access required](#access)
9. [9 Engage configuration](#env)
10. [10 Phasing and spike](#phases)
11. [11 Risks](#risks)
12. [12 References](#refs)

# Configuration Change Monitor: Design Specification

**Status** Draft v0.1 **Date** 22 Nov 2026 **Platform** Genesys Engage, Configuration Server 8.5.x **Implementation** Java

Documented confirmed in Genesys documentation Verify assumption to confirm in the Phase 0 spike (section 10)

## 1Scope

A web application that shows configuration changes made in a Genesys Engage environment. For each change the UI shows the object changed, the previous and new values, the user who made the change, and the timestamp.

Live changes come from the Platform SDK connection to Configuration Server. Gaps (application downtime, disconnects) and history older than the application's own data are filled from Configuration Server's own audit history.

### In scope

- Read-only monitoring of Configuration Server objects across all tenants.
- Live ingestion through the Platform SDK, and backfill from `-dumpauditxml` exports and read-only queries of the history log tables.
- Own change store, REST API and a search/browse UI.
- Documented Engage-side configuration (section 9).

### Out of scope

- Log file parsing.
- Any change to Genesys database schemas: no triggers, no CDC, no added tables or indexes. The application only issues `SELECT` against Genesys tables.
- Changing configuration. The application never writes to Configuration Server.
- Periodic full-snapshot diffing. Kept as a future optional feature; the design leaves room for it (section 5.6).

## 2Data sources

| Source | Role | Provides | Phase |
| --- | --- | --- | --- |
| **Platform SDK** `ConfService` notifications | Primary, near real-time feed | Created, updated and deleted events with the object's properties. Previous values come from the application's own cache of object state. User attribution is not yet confirmed. Verify | 1 |
| **`confserv -dumpauditxml`** | Backfill and gap repair. The supported, documented way to read the history log. | Operation, time, object type, DBID and name, user, host, application, tenant, former value and new value. Documented | 2 |
| **History log tables** `cfg_hdb_*` in the Config DB | Backfill and gap repair by read-only query. Same data as the XML export, without needing a CS process. | Table `cfg_hdb_object` holds history records. Column layout and payload encoding are not publicly documented. Verify | 2 |
| **HCA tables** `cfg_hca_*` | To be investigated. The History of Changes Adapter is a Configuration Server component used by Genesys Info Mart to track configuration history. | Content and layout unknown. Do not design against it until the spike has inspected it. Verify | Spike |
| **Message Server Log DB** `g_log_messages`, `g_log_attrs` | Optional enrichment and cross-check. Reads database tables only, not log files. | Audit-level log events from Configuration Server. Which events carry what detail is to be confirmed. Verify | 3 (optional) |

**Design decision.** The XML export is the contract for backfill because it is documented and supported. Direct table reads sit behind the same `HistorySource` interface and are an optimisation. If the table layout turns out to be hard to decode reliably, ship with the XML job only; nothing else in the design changes.

## 3Architecture

```mermaid
flowchart LR
  CS["Configuration Server"] -->|"notifications"| L["SDK Listener"]
  L --> C["Object cache"]
  L --> N["Normaliser"]
  C --> N
  CS -.->|"audit export job"| X["XML drop directory"]
  DB[("Config DB cfg_hdb_*")] -.->|"read-only SELECT"| H["History reader"]
  X --> H
  H --> N
  N --> R["Reconciler"]
  R --> S[("Change store")]
  S --> A["REST API"]
  A --> U["Web UI"]
```

| Component | Responsibility |
| --- | --- |
| SDK Listener | Maintains the Configuration Server connection, subscribes to object changes, keeps the object cache current, emits provisional change events. |
| Object cache | Latest known state of every tracked object. Source of previous values and of DBID-to-name resolution. |
| History reader | Two implementations of `HistorySource`: `AuditXmlSource` (parses export files) and `HdbJdbcSource` (polls history tables). Emits audit change events. |
| Normaliser | Converts both source formats to the canonical `ChangeEvent` (section 4), masks sensitive values. |
| Reconciler | De-duplicates and merges events from the different sources, tracks per-source watermarks, triggers backfill after gaps. |
| Change store | The application's own relational database. Independent of the Genesys databases. |
| REST API and UI | Search, filter and display (section 6). |

## 4Data model

### 4.1 Canonical ChangeEvent

| Field | Type | Notes |
| --- | --- | --- |
| `id` | UUID | Internal key. |
| `occurredAt` | timestamp (UTC) | Timestamp shown in the UI. Audit time when available, otherwise SDK receipt time. |
| `operation` | enum | `CREATE`, `UPDATE`, `DELETE`, `OTHER`. Audit `operation_type` is an internal Configuration Server enumeration and needs a mapping table (spike). Verify |
| `objectType` | string | For example `CfgCampaign`. |
| `objectDbid` | int | Unique per object type and Config DB. |
| `objectName` | string | Name at the time of the change. Taken from the cache or the audit record. |
| `tenant`, `tenantDbid` | string, int | Tenant owning the object. |
| `userName` | string | User making the change. Nullable on provisional SDK events. |
| `userApplication`, `userHost` | string | Client application and host or IP the change came from. Available in audit records, so a useful extra column. |
| `userTenant` | string | Tenant of the user. |
| `changes[]` | list | Property-level changes: `path`, `oldValue`, `newValue`. Values stored as display strings, links resolved to names with the DBID kept. |
| `sources[]` | list | Which sources saw this change: `SDK`, `AUDIT_XML`, `AUDIT_DB`, each with its source reference. |
| `status` | enum | `PROVISIONAL` (SDK only), `CONFIRMED` (matched to an audit record), `AUDIT_ONLY` (found by backfill), `UNCONFIRMED` (SDK event with no audit match after the grace period). |
| `ingestedAt` | timestamp | For lag monitoring. |

### 4.2 Source field mapping

| UI field | SDK event | Audit XML (`CfgAuditEntry`) |
| --- | --- | --- |
| Object changed | Object type, DBID; name from cache | `object_type`, `object_dbid`, `object` |
| Previous value | Cache state before the update Verify | `CfgHistoryRecord/former_value` Documented |
| New value | Updated object state | `CfgHistoryRecord/action` |
| User | Not confirmed Verify | `user_name`, `user_tenant`, `application`, `host` |
| Timestamp | Event receipt time | `operation_time` (format and time zone to confirm, see below) Verify |

Audit records express links between objects by DBID (for example `linkDBID`). The normaliser resolves them to names through the object cache, and keeps the DBID so a rename later does not break old entries. If the object has since been deleted, show the DBID.

The audit sample in the Genesys documentation shows `operation_time="[01/07/14 09:35:04]"`. That format is ambiguous (day/month order, two-digit year, no zone). Capture real samples from the target environment and fix the parser to the observed pattern and the Configuration Server host's time zone, which is a configuration setting of the monitor.

### 4.3 Store tables

| Table | Purpose |
| --- | --- |
| `change_event` | One row per change (fields above). |
| `change_detail` | One row per changed property: `event_id`, `path`, `old_value`, `new_value`. |
| `source_ref` | `event_id`, `source`, `source_key`. Unique on `(source, config_db_id, source_key)`, which makes ingestion idempotent. For audit sources `source_key` is the audit record `id`. |
| `ingest_state` | Per source: last processed key and time, connection state, last disconnect, last successful backfill. |
| `object_snapshot` (optional) | Persisted copy of the object cache so a restart does not lose previous-value context. Without it the cache is rebuilt from Configuration Server at start-up and the first change after a restart relies on the audit record for its former value. |

## 5Component specifications

### 5.1 SDK Listener

- Use the Genesys Platform SDK for Java, Configuration Protocol and Configuration Object Model (COM) application block. Confirm the SDK release against your Configuration Server version.
- Connect with `ConfServerProtocol` and a `ConfService` from `ConfServiceFactory`. Each Configuration Server connection needs its own `ConfService` instance. Documented
- Configure primary and backup endpoints with the SDK's warm standby support. Use the application name and application type configured in section 8.
- Subscribe with a `NotificationQuery` passed to `ConfService.subscribe`, one query per tracked object type and tenant. Subscribe to classes, not structures: a structure change arrives as a change of its parent class. Documented
- Tracked object types are configurable. Default: all types.
- **Start-up:** read every tracked object once to prime the cache before processing events.
- **On an update event:** take the cached state as *old*, refresh the object to get *new*, compute the property-level difference, resolve linked DBIDs to names, emit a `PROVISIONAL` event, then replace the cache entry. Capture the old state before the refresh. Verify
- **On create or delete:** emit with the full new state or full former state respectively.
- **On disconnect or restart:** record the disconnect time in `ingest_state`, reconnect, re-prime the cache, and ask the Reconciler for a gap backfill covering the outage plus a safety margin.
- Configuration Server's history log records client sessions and can return changes made while a client was disconnected when the client restores its session. Whether the SDK reconnect path does this automatically, and how far back it reaches (`expiration` 1 to 30 days, 1000 records per response), is a spike question. Even if it works, the audit backfill stays as the safety net. Verify

### 5.2 Audit XML source (`AuditXmlSource`)

Configuration Server produces the export; the Java application only reads files. This keeps the application off the Configuration Server host and needs no Genesys credentials.

- **Export job** (section 9.4) runs on the Configuration Server host and writes files to a drop directory the application can read (shared mount or file transfer).
- **Parsing:** streaming (StAX), as a full export can be large. Per `CfgAuditEntry` read the attributes `id`, `operation_type`, `operation_time`, `object_type`, `object_dbid`, `object`, `user_name`, `host`, `application`, `application_dbid`, `user_tenant`, `user_tenant_dbid`, `tenant`, `tenant_dbid`, and the child `CfgHistoryRecord` with `former_value` and `action`. Documented
- The former value and the action contain update structures (for example `CfgCampaignUpdate`) holding only the changed properties. Flatten them into `changes[]` using the same property paths the SDK path produces, so both sources diff identically.
- **File handling:** process each file once (record file name and checksum), move to `processed/` on success and `failed/` on error. Re-importing an overlapping file is safe because of the unique `source_key`.
- Unknown `operation_type` values map to `OTHER` and are logged, never dropped.

### 5.3 History table source (`HdbJdbcSource`)

- Read-only JDBC connection to the Configuration Database, with a database account limited to `SELECT` on the history tables.
- Poll `cfg_hdb_object` for rows newer than the stored watermark. The watermark column, the payload column and its encoding are determined in the spike. Verify
- Rows are purged by Configuration Server according to `audit-max-records` and `audit-expiration` (section 9.1). A row can disappear between polls, so the poll interval must be well below the retention in practice (default 30 seconds) and a gap larger than the retention is reported as unrecoverable.
- Use a short query timeout and a dedicated small connection pool. This database belongs to Configuration Server and the monitor must never contend with it.
- Isolate the schema knowledge in one class. A Configuration Server upgrade that changes the tables then breaks one adapter, and the XML source continues to work.

### 5.4 Reconciler

1. Normalise the incoming event and compute its `(source, config_db_id, source_key)`. If it already exists, stop.
2. For an audit event, look for an unmatched `PROVISIONAL` event with the same object type, DBID and operation, whose time is within the match tolerance (default 10 seconds, to absorb clock skew).
3. If found, merge: copy user, application and host from the audit event, keep the audit former value when the SDK before-state is missing or different, set `status = CONFIRMED`, add the audit source reference.
4. If not found, insert as `AUDIT_ONLY`.
5. A provisional event with no audit match after the grace period (default 15 minutes, longer than the history poll or export interval) becomes `UNCONFIRMED`. It stays visible, flagged in the UI.
6. **Gap handling:** a backfill window is opened on application restart, on any SDK disconnect longer than a threshold, and on demand from an admin endpoint. The window starts at the last confirmed audit time minus an overlap (default 5 minutes) and ends now.
7. **Source priority for display:** audit values win over SDK values for user, application, host and timestamp. SDK values are shown only until the audit record arrives.

### 5.5 Configuration of the monitor

```
monitor:
  configServer:
    primary: { host: cs-prim.example.net, port: 2020 }
    backup:  { host: cs-bak.example.net,  port: 2020 }
    clientName: ConfigChangeMonitor
    clientAppType: ThirdPartyServer   # per section 8
    user: svc_cfgmon                  # password from secret store
    tls: true
    trackedTypes: ALL
  auditXml:
    dropDir: /data/cfgaudit/incoming
    pollSeconds: 60
  historyDb:                          # optional, section 5.3
    enabled: false
    jdbcUrl: jdbc:...                 # read-only account
    pollSeconds: 30
  reconcile:
    matchToleranceSeconds: 10
    graceMinutes: 15
    backfillOverlapMinutes: 5
  csTimeZone: Europe/London           # for audit timestamps
  retentionDays: 400                  # own store
  masking:
    keyPatterns: [password, passwd, secret, token, key]
```

### 5.6 Future: snapshot diff

Not built now. Keep the object cache behind an interface (`ObjectStateProvider`) and keep the Reconciler source-agnostic, so a later scheduled job can read all objects, compare to the last stored snapshot, and emit `SNAPSHOT`-sourced events through the same pipeline.

## 6API and UI

| Endpoint | Purpose |
| --- | --- |
| `GET /api/changes` | Search. Filters: `from`, `to`, `objectType`, `tenant`, `objectName`, `user`, `application`, `operation`, `status`, free text. Cursor pagination, newest first. |
| `GET /api/changes/{id}` | One change with all property-level differences and source references. |
| `GET /api/changes/export` | CSV of the current filter. |
| `GET /api/status` | Per-source health: connection state, last event time, lag, last backfill, unrecoverable gaps. |
| `POST /api/admin/backfill` | Admin only. Start a backfill for a time window. |

### UI

- **List view:** timestamp, operation, object type and name, tenant, user, application. Filters across the top, live refresh for new rows.
- **Detail view:** the four required items (object, previous and new value, user, timestamp) with a property table showing old and new side by side. Source and status shown, with an explanation for `PROVISIONAL` and `UNCONFIRMED`.
- **Status banner:** visible when the SDK connection is down or a gap has not been repaired, so users know the list may be incomplete.

## 7Security and operations

- **Sensitive values:** mask at ingestion so they are never stored. Always mask Person passwords, Database Access Point and connection passwords, and any option or annex key matching the configured patterns. Store a placeholder and a "changed" marker so the UI still shows that the value changed.
- **UI access:** authenticate through the organisation's SSO or LDAP. Roles: `viewer` and `admin` (backfill, settings). TLS between browser and server.
- **Secrets:** service account and database credentials come from a secret store or environment, not from the configuration file.
- **Time:** store UTC, display in the user's zone. Keep the monitor host on NTP; clock skew relative to Configuration Server affects event matching.
- **Volume:** estimate in the spike from the history table row count over a known period. Bulk operations (imports, migrations) produce bursts; ingestion must batch and not drop events.
- **Observability:** health endpoint, metrics for ingest lag per source, events per minute, parse failures, unmatched events and backfill duration. Alert on SDK disconnect beyond a threshold, on audit lag beyond the grace period, and on any gap larger than the audit retention.
- **High availability:** the Listener is a single active instance (leader election or a stand-by that starts on failure). Duplicate events from two instances are harmless because ingestion is idempotent, but two instances double the load on Configuration Server.
- **Retention of the monitor's own store:** configurable, default 400 days.

## 8Access required

| Item | Detail | Needed for |
| --- | --- | --- |
| Client Application object in Configuration Server | An Application of a type allowed to connect as a client (for example Third Party Server) with a server port if required. The SDK identifies itself with this name and type. Add the primary (and backup) Configuration Server in its connections as your security model requires. Verify | SDK |
| Service Person (read-only) | A dedicated user, for example `svc_cfgmon`, enabled and able to log in. Put it in an Access Group granted **Read** on every tenant's object folders, including Environment. Do not grant Create, Change or Delete. If your policy requires it, also grant Read and Execute on the client Application object. Verify | SDK |
| Network | TCP from the monitor to the Configuration Server port, primary and backup. Use the secure port if TLS is deployed. | SDK |
| Read-only DB account | `SELECT` only, on the history tables of the Configuration Database (and `cfg_hca_*` if the spike justifies it). Network access to the database listener. Not needed if only the XML source is used. | 5.3 |
| Export job account and directory | An OS account on the Configuration Server host that may run `confserv`, read its configuration file and write to the drop directory. The monitor needs read (and move) access to that directory. | 5.2 |
| Log DB read-only account | `SELECT` on `g_log_messages` and `g_log_attrs`. Only for the optional phase 3. | Optional |
| Monitor's own database | Any supported relational database owned by the application team. | Store |

**Visibility follows permissions.** Configuration Server only sends notifications for objects the service user can read. Any object or folder the account cannot read is a silent blind spot in the live feed. Test by creating a change in each tenant and in each major object type. The audit history is not affected by this.

## 9Genesys Engage configuration

Changes in this section are made by the Engage administrator, in Genesys Administrator or GAX, and are the only changes the project makes to the environment.

### 9.1 Configuration Server history log

The history log is enabled by default and cannot be turned off permanently. Records are stored in the Configuration Database, and Configuration Server Proxies read from the master. Set these options in the `[history-log]` section of the **Application object of each Configuration Server** (primary and backup). All take effect immediately. Documented

| Option | Default | Valid | Recommended | Why |
| --- | --- | --- | --- | --- |
| `active` | true | true, false | true | Setting false loses history. Use only briefly for heavy updates; it returns to true on restart. |
| `write-former-value` | true | true, false | **true** | Required for previous values. Setting it to false for a bulk update means those changes have no former value. |
| `expiration` | 30 | 1 to 30 | Leave default | Days of records kept for client session restore. |
| `max-records` | 1000 | 1 to 1000 | Leave default | Records returned to a client per history request. Not the audit retention limit. |
| `audit-expiration` | 365 | Up to 365, must exceed `expiration` | 90 to 365 | Days of extended audit history kept. Must cover the longest outage you accept for the monitor, plus margin. |
| `audit-max-records` | 50000 | Must exceed `max-records` | Size to expected volume, no more than 100000 | Cap on stored audit records. Oldest records are deleted when reached. Genesys advises against going above 100000 for performance. |
| `client-expiration` | 1 | 1 to 30 | Leave default | Interval for expiry checks (documented under Configuration Server Proxy). |

- Configuration Server purges history on a timer (documented as every 30 minutes). Both audit limits apply, so the effective retention is whichever is reached first.
- **Version:** a Genesys community thread reports that release 8.5.101.19 ignored `audit-expiration` and `audit-max-records`, and that 8.5.101.24 or later is needed. Confirm the running release. Verify
- Writing the history log can affect Configuration Server performance with very large updates. Plan bulk imports with that in mind and agree in advance whether `write-former-value` may be switched off for them.
- An 8.5.0 documentation note says the history log does not give complete information about changes to assigned access permissions. Check whether permission changes are captured in your release and tell users if they are not. Verify
- Genesys recommends an alarm on log event `21-22138`, raised when writing to the history log fails.

### 9.2 History of Changes Adapter tables (`cfg_hca_*`)

The HCA is a Configuration Server component used by Genesys Info Mart. I could not find public documentation of its tables. Treat it as an investigation, not a dependency:

1. Ask whether Genesys Info Mart is deployed. If it is, HCA is likely already configured and in use, and must not be reconfigured.
2. List what exists, then inspect with a read-only account:

```
-- PostgreSQL
SELECT table_name FROM information_schema.tables
 WHERE table_name ILIKE 'cfg\_hdb%' OR table_name ILIKE 'cfg\_hca%';

-- SQL Server
SELECT name FROM sys.tables WHERE name LIKE 'cfg[_]hdb%' OR name LIKE 'cfg[_]hca%';

-- Oracle
SELECT table_name FROM user_tables
 WHERE table_name LIKE 'CFG\_HDB%' ESCAPE '\' OR table_name LIKE 'CFG\_HCA%' ESCAPE '\';
```

3. Record column names, key and timestamp columns, and how the payload is stored. Compare a known change in the GUI against the rows it produces.
4. If the layout is not documented, ask Genesys Customer Care what read access is supported. This is the reason the XML export is the primary backfill.

### 9.3 Message Server and Log DB (optional, phase 3)

Only needed if phase 3 enrichment or cross-check is approved. Configuration Server writes its Audit-level events to Message Server, which stores them in the Log Database. This is table access, not log parsing. Documented

1. Create a blank database for the Log DB on a supported DBMS.
2. From the `scripts` folder in the Message Server installation, run the initialisation script for your DBMS (`init_<dbms>.sql`, or `init_multilang_<dbms>.sql` for multi-language). From 8.5.1 the init scripts no longer drop existing tables; when re-initialising, run `drop_tables_<dbms>.sql` first. For a multi-language SQL Server database set `utf8-ucs2=true` in the `[dbclient]` section of the Database Access Point annex.
3. Create a **Database Access Point** Application for the Log DB and add it to the **Connections** of the Message Server Application.
4. On the Message Server Application set:

   ```
   [messages]
   db-storage=true
   ```
5. On the Configuration Server Applications (primary and backup), make sure each has a connection to Message Server and set:

   ```
   [log]
   verbose=standard
   standard=network
   print-attributes=true
   ```

   Use `verbose=trace` and `trace=network` only if required. Trace level produces far more records and can affect performance.
6. Identify which Configuration Server events are Audit logs in the Framework Combined Log Events Help for your release, and confirm in the spike which of them carry user and object detail.
7. Create a read-only account for the monitor and plan retention of the Log DB with the Genesys guide "How to Manage Log Records". The Log DB grows continuously.

### 9.4 Audit export job

Documented behaviour: `-dumpauditxml <file> [-last <days>]` starts a Configuration Server instance (any instance in the configuration, not necessarily the one running), exports the audit history, then terminates. Without `-last` the whole audit history is exported. Documented

- Run on the Configuration Server host with the same startup arguments as the production instance, plus the export argument. Check with Genesys Customer Care whether to use a dedicated Application object so the export instance does not conflict with the running server's port or lock. Verify
- **Schedule:** nightly with `-last 2` (overlap on purpose, de-duplication handles it). After any monitor outage longer than the live gap tolerance, run once with `-last <days>` covering the outage.
- **Output:** write to a temporary name and rename on completion so the monitor never reads a partial file, for example `audit_20261122T0200.xml`.
- **Failure handling:** alert on a non-zero exit or a missing file. Remove exported files after a retention period (default 14 days).
- An automated job needs the database credentials Configuration Server already uses; secure the configuration file and the drop directory accordingly.

### 9.5 Environment checklist

| # | Task | Owner |
| --- | --- | --- |
| 1 | Confirm Configuration Server release (8.5.101.24 or later for audit options) on primary, backup and any proxies. | Engage admin |
| 2 | Set `[history-log]` options on primary and backup (9.1). | Engage admin |
| 3 | Create client Application, service Person and Access Group with Read on all tenants (section 8). | Engage admin |
| 4 | Open network path monitor to Configuration Server (and DB if used). | Network |
| 5 | Create export job, drop directory and permissions (9.4). | Engage admin, OS admin |
| 6 | Create read-only DB account for the history tables (5.3), if used. | DBA |
| 7 | Phase 3 only: Log DB, Database Access Point, Message Server and Configuration Server log options (9.3). | Engage admin, DBA |

## 10Phasing and Phase 0 spike

| Phase | Deliverable |
| --- | --- |
| 0 Spike | Answers to the questions below, using a test environment and a scripted set of changes. |
| 1 Live feed | SDK Listener, object cache, store, REST API, UI list and detail, status banner. |
| 2 Backfill | Export job, `AuditXmlSource`, Reconciler, gap detection. `HdbJdbcSource` if the spike supports it. |
| 3 Optional | Log DB enrichment. Snapshot diff as a later feature. |

### Spike questions

1. Does the SDK update notification identify the user, application or host? If not, how long after the SDK event does the audit record appear, and does the match rule hold?
2. How does the COM application block expose the object state before an update? Is a self-maintained cache needed, as assumed?
3. After a forced disconnect, does the SDK restore the session and receive the changes missed, and from how far back?
4. Layout of `cfg_hdb_*` and `cfg_hca_*`: key, timestamp and payload columns, payload encoding, and whether the XML export and the table rows carry the same content.
5. Value mapping for `operation_type`, and the exact format and time zone of `operation_time`, from real samples of create, update, delete and rename.
6. Are access permission changes, Person password resets, option and annex changes and folder moves captured by both the SDK and the audit history?
7. Daily change volume and size of the audit payloads in production.
8. Exact command line and port or lock behaviour for running `-dumpauditxml` beside a running Configuration Server.

Test matrix for the scripted changes: create, change a property, change a link between objects, rename, move to another folder, delete, bulk change, change in a second tenant, and a change made by a different user from a different application.

## 11Risks

| Risk | Impact | Mitigation |
| --- | --- | --- |
| SDK events lack user attribution | Live rows show no user until the audit record arrives | Status `PROVISIONAL`, audit merge, short audit poll interval or export schedule. |
| History table layout is undocumented | Direct reads break on upgrade or cannot be decoded | Adapter isolation, XML export as the supported path. |
| Monitor down longer than audit retention | Unrecoverable gap | Retention sized in 9.1, gap reported in the UI and status API, alert on outage. |
| Service account cannot read some objects | Silent blind spot in live feed | Read on all tenants, test matrix in the spike, audit backfill covers it. |
| Bulk updates with `write-former-value=false` | Missing previous values | Agree a change procedure; UI shows "former value not recorded". |
| Permission changes not fully recorded | Incomplete audit of access changes | Confirm in the spike; document the limit for users. |
| Export job conflicts with running Configuration Server | Port or lock error, outage risk | Confirm procedure with Genesys Customer Care; test in non-production first. |
| Sensitive values in change history | Credential exposure | Masking at ingestion (section 7). |

## 12References

- [Configuration history of changes and `-dumpauditxml`](https://docs.genesys.com/Documentation/FR/8.5.1/Dep/ConfHistCh)
- [History Log and `[history-log]` options](https://docs.genesys.com/Documentation/FR/latest/Dep/HistLog)
- [`[history-log]` section (Configuration Server Proxy)](https://docs.genesys.com/Documentation/FR/latest/CORM/CSPHistLogSect)
- [How to Set Up and Use an Audit Trail](https://docs.genesys.com/Documentation/FR/latest/MLUG/AuditTrail)
- [Initialize the Centralized Log Database](https://docs.genesys.com/Documentation/FR/8.5.1/Dep/DepLogDB)
- [Platform SDK: Using the Configuration Object Model Application Block](https://docs.genesys.com/Documentation/PSDK/latest/Developer/UsingtheCOMAB)
- [Glossary: History of Changes Adapter](https://docs.genesys.com/Glossary:History_of_Changes_Adapter)
- [Genesys Community: history-log records in the database (`cfg_hdb_object`)](https://community.genesys.com/discussion/where-do-i-find-the-history-log-records-in-the-database)
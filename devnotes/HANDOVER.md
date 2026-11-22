# altoid — handover and implementation notes

This document supplements the product spec (`Config Change Monitor Spec.md`) with POC delivery detail, design choices, and operational notes. It is aimed at developers continuing the work—not end-user install steps (see the repository root `README.md`).

## Current scope

The application delivers:

- **Phase 1:** Configuration Server SDK listener, provisional change events, SQLite persistence, REST API, list/detail web UI (light/dark theme), sensitive value masking.
- **Phase 2 (partial):** Manual and drop-folder audit XML ingest, reconciler merge with SDK provisionals, activity console in the UI.

Not implemented or only stubbed vs the full spec: scheduled backfill jobs, CSV export, grace-period UNCONFIRMED sweeps, full configuration snapshot walks.

## Quick reference (developer)

- Entry point: `com.altoid.AltoidMain`
- Config: per-environment files `config/altoid-<env>.yaml` (see `config/README.md`); CS password: `ALTOID_CS_PASSWORD`
- Launcher: `./bin/altoid dev` → `config/altoid-dev.yaml`, data under `data/dev/`
- Launcher: `./bin/altoid` (Maven compile + classpath over `libs/java-platform-sdk/lib` and Maven dependencies)
- Schema: `src/main/resources/schema.sql`, applied on DB open

## Audit XML

- **Parser:** `AuditXmlDomParser` (DOM); StAX `AuditXmlParser` is obsolete.
- **Option deltas:** `AuditOptionsDiff` — `list_pair` / `str_pair` under `former_value` / `action`, aligned with the earlier Node POC under `tmp/altoid`.
- **Non-option changes:** `AuditObjectDiff` for Cfg object attributes and folder `objectIDs` shortcuts when options are empty (e.g. application create).
- **Operation types:** Genesys documents 3=create, 4=update, 5=delete; dumps also use **6** heavily (e.g. `CfgPermissions`). `AuditOperationResolver` maps 6→UPDATE and can infer from history `action="add|change|delete"` when needed.
- **Re-import:** Same file SHA still re-processes entries; existing audit source keys **refresh** `change_detail` and `operation` instead of being skipped.
- **Directories:** With `dropDir: data/audit`, poller uses `incoming/`, `processed/`, `failed/`.

## SDK path

- SDK notifications do not include the human operator; user fields are filled when audit rows merge.
- `DeltaChangeExtractor` / `CfgChangeFlattener` build readable paths; prior values improve after cache or snapshot exists for an object.
- **Deltas:** `extractDeltaChanges` only trusts `getAdded*` / `getDeleted*` / `getChanged*` slices plus scalars declared on the concrete delta type (not inherited `CfgObject` getters like `folderId`). Spurious `folderId` 0↔DBID pairs are dropped in `DeltaChangeExtractor`.
- **Permissions (live):** after each successful `retrieveObject` on create/update, `CfgAclSupport` calls `retrieveACL()`, diffs ACE `accessMask` values against cached `permissions/<type>/<dbid>` keys, and stores the new ACL in the object cache/snapshot.
- `ObjectNameResolver` improves display names for DBIDs.

## Reconciliation

- Provisional SDK rows can match audit events within `monitor.reconcile.matchToleranceSeconds` and become **CONFIRMED**.
- Duplicate audit `source_ref` keys trigger **REFRESH** on re-import.

## UI

- Default theme from `monitor.ui.defaultTheme`; browser `localStorage` overrides.
- Bottom **Activity** console polls `/api/activity`; layout uses viewport height so the bar stays visible without scrolling the page.

## Optional snapshot

`monitor.snapshot.enabled` and `onStartup` refresh **known objects only** (already present in the DB), not a full CS export. On-demand: `POST /api/admin/snapshot` when connected.

## Local / sensitive files

- `devnotes/local.md` is gitignored for machine-specific notes.
- Do not commit `data/`, `*.db`, `.env`, or Genesys `libs/`.

## Build

```bash
mvn -DskipTests package
```
# altoid

**altoid** is a Java application that monitors changes in Genesys Configuration Server. It listens for live configuration notifications where enabled, stores change history in a local SQLite database, and provides a small web UI to search events, inspect property-level deltas, and import Genesys audit XML exports for richer before/after detail and user attribution.

## Requirements

- **Java** 11 or newer (11+ language level; recent JDKs such as 21 are fine)
- **Apache Maven** 3.8+
- **Genesys Platform SDK** JARs installed under `libs/java-platform-sdk/lib/` (not included in this repository; obtain from your Genesys installation or distribution)

## Install Platform SDK

Place the Configuration Server Java libraries where the launcher expects them, for example:

```text
libs/java-platform-sdk/lib/*.jar
```

The `./bin/altoid` script adds every JAR in that directory to the classpath.

## Configure

Use one YAML file **per Genesys environment** so SQLite history and audit imports are not mixed. See [config/README.md](config/README.md).

| Config file | Data directory | Typical use |
|-------------|----------------|-------------|
| `config/altoid-dev.yaml` | `data/dev/` | Development CS |
| `config/altoid-lab.yaml` | `data/lab/` | Second lab (HTTP port 8081) |
| `config/altoid.yaml` | `data/` | Default when no env name is passed |

1. Copy or edit the file for your target environment: Configuration Server host/port, HTTP bind address, database path, audit drop folder, UI default theme, and `environment:` label.
2. Set the Configuration Server password via environment variable (not stored in the YAML file by default):

   ```bash
   export ALTOID_CS_PASSWORD='your-cs-password'
   ```

3. Optional: disable live SDK listening with `monitor.configServer.enabled: false` if you only import audit XML offline.

## Run

From the repository root:

```bash
./bin/altoid
```

Pass an **environment name** (maps to `config/altoid-<name>.yaml`), a config path, or set `ALTOID_ENV`:

```bash
./bin/altoid dev
./bin/altoid lab
./bin/altoid config/altoid-lab.yaml
export ALTOID_ENV=dev && ./bin/altoid
```

Run **multiple environments at once** by starting two processes with different config files and **different** `monitor.http.port` values (for example `8080` and `8081`).

Stop with **Ctrl-C**.

Open the UI at the host and port from config (default [http://127.0.0.1:8080/](http://127.0.0.1:8080/) when bound locally).

The launcher compiles the project (`mvn compile`) and starts the embedded HTTP server, SDK listener (if enabled), and audit directory poller (if enabled).

### Remote access (listen on all interfaces)

In your environment config, set:

```yaml
monitor:
  http:
    host: 0.0.0.0
    port: 8080
```

Jetty will accept connections on **every network interface** on that host. Browsers on other machines should use the server’s **IP or hostname** (for example `http://192.168.1.10:8080/`), not `0.0.0.0`.

There is **no built-in authentication** on the UI or API in this POC—only expose the port on networks you trust, or put a reverse proxy / firewall in front of it.

## Data and directories

On a **new host**, you do **not** need to create `data/` beforehand. At startup the application:

| Path | When created |
|------|----------------|
| Parent directory of `monitor.database.path` (default `data/`) | When SQLite opens (`ChangeStore`) |
| `data/altoid.db` | Schema is applied on first open if the file is new |
| `data/audit/incoming/`, `processed/`, `failed/` | When audit XML is enabled (`auditXml.enabled: true`), before polling or UI upload |

If `monitor.auditXml.dropDir` is set to `data/audit`, those three subfolders are created under it. If `dropDir` already ends with `incoming`, `processed/` and `failed/` are created alongside it.

Runtime files under `data/` are listed in `.gitignore` and should not be committed.

## Audit XML import

1. Export history on the Configuration Server host, for example: `confserv -dumpauditxml <file>`.
2. Import by either:
   - **Upload** in the UI (**Import audit XML…**), or
   - **Drop** the file into `data/audit/incoming/` (polled every `monitor.auditXml.pollSeconds`, default 60s).

Re-importing the same file refreshes stored audit entries where the parser or mappings have improved.

Set `monitor.csTimeZone` so audit timestamps in `[MM/DD/YY HH:MM:SS]` format parse correctly for your site.

## Build only

```bash
mvn -DskipTests package
```

## HTTP API (summary)

| Method | Path | Purpose |
|--------|------|---------|
| GET | `/api/changes` | Search/list change events |
| GET | `/api/changes/{id}` | Event detail and property changes |
| GET | `/api/status` | SDK / audit ingest connection summary |
| GET | `/api/activity` | Recent activity log lines for the UI console |
| POST | `/api/admin/audit/import` | Multipart audit XML upload |
| POST | `/api/admin/snapshot` | Refresh known-object snapshots (when enabled in config) |
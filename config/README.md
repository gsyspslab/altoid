# Per-environment configuration

Each Genesys Configuration Server environment should use its **own config file**, **SQLite database**, and **audit drop directories** so history is not mixed.

| File | Purpose |
|------|---------|
| `altoid.yaml` | Default when you run `./bin/altoid` with no arguments (legacy paths under `data/`) |
| `altoid-dev.yaml` | Development; data under `data/dev/` |
| `altoid-lab.yaml` | Example second env; data under `data/lab/`, HTTP port **8081** |

## Run

```bash
./bin/altoid dev          # → config/altoid-dev.yaml
./bin/altoid lab          # → config/altoid-lab.yaml
./bin/altoid config/altoid-lab.yaml

export ALTOID_ENV=dev
./bin/altoid              # uses ALTOID_ENV when no argument
```

Set `ALTOID_CS_PASSWORD` for the target Configuration Server before starting.

## Network access

Set `monitor.http.host` to `0.0.0.0` in the environment file to allow UI access from other hosts (use the machine’s real IP in the browser URL). Default `127.0.0.1` is local-only.

## Add an environment

1. Copy `altoid-lab.yaml` to `altoid-<name>.yaml`.
2. Set `environment: <name>`.
3. Set unique `monitor.database.path` and `monitor.auditXml.dropDir` (e.g. `data/<name>/...`).
4. Use a unique `monitor.http.port` if running **more than one instance** at the same time.
5. Point `monitor.configServer.primary` at that environment’s Configuration Server.

All of `data/` is gitignored; each environment’s tree is created on first start.
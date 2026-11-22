CREATE TABLE IF NOT EXISTS change_event (
    id TEXT PRIMARY KEY,
    occurred_at TEXT NOT NULL,
    operation TEXT NOT NULL,
    object_type TEXT,
    object_dbid INTEGER,
    object_name TEXT,
    tenant TEXT,
    tenant_dbid INTEGER,
    user_name TEXT,
    user_application TEXT,
    user_host TEXT,
    user_tenant TEXT,
    status TEXT NOT NULL,
    ingested_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_change_event_occurred ON change_event(occurred_at DESC);
CREATE INDEX IF NOT EXISTS idx_change_event_object ON change_event(object_type, object_dbid);
CREATE INDEX IF NOT EXISTS idx_change_event_status ON change_event(status);

CREATE TABLE IF NOT EXISTS change_detail (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    event_id TEXT NOT NULL REFERENCES change_event(id) ON DELETE CASCADE,
    path TEXT NOT NULL,
    old_value TEXT,
    new_value TEXT
);

CREATE INDEX IF NOT EXISTS idx_change_detail_event ON change_detail(event_id);

CREATE TABLE IF NOT EXISTS source_ref (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    event_id TEXT NOT NULL REFERENCES change_event(id) ON DELETE CASCADE,
    source TEXT NOT NULL,
    source_key TEXT NOT NULL,
    UNIQUE(source, source_key)
);

CREATE TABLE IF NOT EXISTS ingest_state (
    source TEXT PRIMARY KEY,
    last_source_key TEXT,
    last_event_at TEXT,
    connection_state TEXT NOT NULL,
    last_disconnect_at TEXT,
    last_backfill_at TEXT,
    detail TEXT
);

CREATE TABLE IF NOT EXISTS audit_import_file (
    sha256 TEXT PRIMARY KEY,
    file_name TEXT NOT NULL,
    imported_at TEXT NOT NULL,
    status TEXT NOT NULL,
    events_imported INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS object_snapshot (
    object_type TEXT NOT NULL,
    object_dbid INTEGER NOT NULL,
    tenant_dbid INTEGER,
    object_name TEXT,
    snapshot_json TEXT,
    updated_at TEXT NOT NULL,
    PRIMARY KEY (object_type, object_dbid)
);
import os
from contextlib import contextmanager

import psycopg2
import psycopg2.extras
from dotenv import load_dotenv

load_dotenv()

ALLOWED_TABLES = frozenset(
    {
        "cfg_hdb_object",
        "cfg_hdb_last_login",
        "cfg_hca_object",
        "cfg_hca_link",
    }
)


def _dsn() -> str:
    return (
        f"host={os.environ.get('HDB_HOST', '127.0.0.1')} "
        f"port={os.environ.get('HDB_PORT', '5432')} "
        f"dbname={os.environ.get('HDB_DATABASE', 'gsys_cfg')} "
        f"user={os.environ.get('HDB_USER', 'genesys')} "
        f"password={os.environ.get('HDB_PASSWORD', '')} "
        f"connect_timeout=8 "
        f"options='-c default_transaction_read_only=on'"
    )


@contextmanager
def connection():
    conn = psycopg2.connect(_dsn())
    try:
        yield conn
    finally:
        conn.close()


def ping() -> dict:
    with connection() as conn:
        with conn.cursor() as cur:
            cur.execute("SELECT current_database(), current_user, version()")
            db, user, version = cur.fetchone()
            cur.execute(
                "SELECT COUNT(*) FROM cfg_hdb_object"
            )
            (count,) = cur.fetchone()
    return {
        "database": db,
        "user": user,
        "postgresVersion": version.split(",")[0],
        "hdbObjectRows": int(count),
    }


def list_events(
    *,
    limit: int,
    offset: int,
    object_type: str | None,
    user_name: str | None,
    oper_type: int | None,
    search: str | None,
    since_id: int | None,
) -> tuple[list[dict], int]:
    clauses = ["1=1"]
    params: list = []

    if object_type:
        clauses.append("object_type ILIKE %s")
        params.append(f"%{object_type.strip()}%")
    if user_name:
        clauses.append("user_name ILIKE %s")
        params.append(f"%{user_name.strip()}%")
    if oper_type is not None:
        clauses.append("oper_type = %s")
        params.append(oper_type)
    if search:
        clauses.append(
            "(object ILIKE %s OR CAST(object_dbid AS TEXT) ILIKE %s OR host ILIKE %s)"
        )
        like = f"%{search.strip()}%"
        params.extend([like, like, like])
    if since_id is not None:
        clauses.append("id > %s")
        params.append(since_id)

    where = " AND ".join(clauses)
    sql_count = f"SELECT COUNT(*) AS cnt FROM cfg_hdb_object WHERE {where}"
    sql_rows = f"""
        SELECT id, oper_type, oper_time,
               to_timestamp(oper_time) AT TIME ZONE 'UTC' AS occurred_at,
               object_type, object_dbid, object,
               user_name, user_dbid, application, application_dbid,
               tenant, tenant_dbid, user_tenant, host
        FROM cfg_hdb_object
        WHERE {where}
        ORDER BY oper_time DESC, id DESC
        LIMIT %s OFFSET %s
    """
    with connection() as conn:
        with conn.cursor(cursor_factory=psycopg2.extras.RealDictCursor) as cur:
            cur.execute(sql_count, params)
            total = int(cur.fetchone()["cnt"])
            cur.execute(sql_rows, params + [limit, offset])
            rows = [dict(r) for r in cur.fetchall()]
    for r in rows:
        if r.get("occurred_at") is not None:
            r["occurred_at"] = r["occurred_at"].isoformat()
        for k in ("id", "object_dbid", "user_dbid", "application_dbid", "tenant_dbid"):
            if r.get(k) is not None:
                r[k] = int(r[k])
    return rows, total


def get_event(event_id: int) -> dict | None:
    sql = """
        SELECT id, oper_type, oper_time,
               to_timestamp(oper_time) AT TIME ZONE 'UTC' AS occurred_at,
               object_type, object_type_id, object_dbid, object,
               user_name, user_dbid, application, application_dbid,
               tenant, tenant_dbid, user_tenant, user_tenant_dbid, host,
               convert_from(object_data, 'UTF8') AS object_data_xml,
               length(object_data) AS object_data_bytes
        FROM cfg_hdb_object
        WHERE id = %s
    """
    with connection() as conn:
        with conn.cursor(cursor_factory=psycopg2.extras.RealDictCursor) as cur:
            cur.execute(sql, (event_id,))
            row = cur.fetchone()
    if not row:
        return None
    out = dict(row)
    if out.get("occurred_at") is not None:
        out["occurred_at"] = out["occurred_at"].isoformat()
    for k in (
        "id",
        "object_dbid",
        "user_dbid",
        "application_dbid",
        "tenant_dbid",
        "object_data_bytes",
    ):
        if out.get(k) is not None:
            out[k] = int(out[k])
    return out


def table_columns(table: str) -> list[dict]:
    if table not in ALLOWED_TABLES:
        raise ValueError("table not allowed")
    sql = """
        SELECT column_name, data_type, is_nullable
        FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = %s
        ORDER BY ordinal_position
    """
    with connection() as conn:
        with conn.cursor(cursor_factory=psycopg2.extras.RealDictCursor) as cur:
            cur.execute(sql, (table,))
            return [dict(r) for r in cur.fetchall()]


def table_preview(table: str, limit: int = 25) -> list[dict]:
    if table not in ALLOWED_TABLES:
        raise ValueError("table not allowed")
    limit = max(1, min(limit, 100))
    if table == "cfg_hdb_object":
        sql = f"""
            SELECT id, oper_type, to_timestamp(oper_time) AT TIME ZONE 'UTC' AS occurred_at,
                   object_type, object_dbid, object, user_name,
                   length(object_data) AS payload_bytes
            FROM cfg_hdb_object
            ORDER BY id DESC
            LIMIT %s
        """
    else:
        sql = f"SELECT * FROM {table} ORDER BY 1 DESC LIMIT %s"
    with connection() as conn:
        with conn.cursor(cursor_factory=psycopg2.extras.RealDictCursor) as cur:
            cur.execute(sql, (limit,))
            rows = [dict(r) for r in cur.fetchall()]
    for r in rows:
        for k, v in list(r.items()):
            if hasattr(v, "isoformat"):
                r[k] = v.isoformat()
            elif isinstance(v, memoryview):
                r[k] = f"<bytes {len(v)}>"
            elif isinstance(v, (bytes, bytearray)):
                r[k] = f"<bytes {len(v)}>"
            elif v is not None and k in ("id", "object_dbid", "person_dbid", "app_dbid"):
                try:
                    r[k] = int(v)
                except (TypeError, ValueError):
                    pass
    return rows


def distinct_object_types() -> list[str]:
    with connection() as conn:
        with conn.cursor() as cur:
            cur.execute(
                "SELECT DISTINCT object_type FROM cfg_hdb_object "
                "WHERE object_type IS NOT NULL ORDER BY 1"
            )
            return [r[0] for r in cur.fetchall()]


def oper_type_counts() -> list[dict]:
    with connection() as conn:
        with conn.cursor(cursor_factory=psycopg2.extras.RealDictCursor) as cur:
            cur.execute(
                "SELECT oper_type, COUNT(*) AS n FROM cfg_hdb_object "
                "GROUP BY oper_type ORDER BY oper_type"
            )
            return [dict(r) for r in cur.fetchall()]
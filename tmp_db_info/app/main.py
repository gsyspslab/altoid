import os
from pathlib import Path

from fastapi import FastAPI, HTTPException, Query
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles

from app import db
from app.hdb_parser import parse_history_xml
from app.operations import operation_label

STATIC = Path(__file__).resolve().parent.parent / "static"

app = FastAPI(title="cfg_hdb POC", version="0.1.0")


@app.get("/api/status")
def api_status():
    try:
        info = db.ping()
        info["source"] = "postgresql:cfg_hdb_object"
        info["operTypes"] = db.oper_type_counts()
        return info
    except Exception as e:
        raise HTTPException(status_code=503, detail=str(e)) from e


@app.get("/api/events")
def api_events(
    limit: int = Query(50, ge=1, le=200),
    offset: int = Query(0, ge=0),
    object_type: str | None = None,
    user: str | None = None,
    oper_type: int | None = None,
    q: str | None = None,
    since_id: int | None = None,
):
    try:
        rows, total = db.list_events(
            limit=limit,
            offset=offset,
            object_type=object_type,
            user_name=user,
            oper_type=oper_type,
            search=q,
            since_id=since_id,
        )
        for r in rows:
            r["operation"] = operation_label(r.get("oper_type"))
        return {"items": rows, "total": total, "limit": limit, "offset": offset}
    except Exception as e:
        raise HTTPException(status_code=503, detail=str(e)) from e


@app.get("/api/events/{event_id}")
def api_event_detail(event_id: int):
    try:
        row = db.get_event(event_id)
    except Exception as e:
        raise HTTPException(status_code=503, detail=str(e)) from e
    if row is None:
        raise HTTPException(status_code=404, detail="not found")
    parsed = parse_history_xml(row.get("object_data_xml"))
    row["operation"] = operation_label(row.get("oper_type"))
    row["changes"] = parsed["changes"]
    row["parseMeta"] = {
        "error": parsed.get("error"),
        "hasXml": bool(row.get("object_data_xml")),
    }
    return row


@app.get("/api/filters/object-types")
def api_object_types():
    try:
        return {"items": db.distinct_object_types()}
    except Exception as e:
        raise HTTPException(status_code=503, detail=str(e)) from e


@app.get("/api/explore/tables")
def api_tables():
    return {
        "items": [
            {
                "name": t,
                "notes": _table_blurb(t),
            }
            for t in sorted(db.ALLOWED_TABLES)
        ]
    }


def _table_blurb(name: str) -> str:
    return {
        "cfg_hdb_object": "Extended audit history (same payload family as -dumpauditxml).",
        "cfg_hdb_last_login": "Last login per Person DBID.",
        "cfg_hca_object": "HCA (Info Mart) object history — often empty unless HCA is deployed.",
        "cfg_hca_link": "HCA link table.",
    }.get(name, "")


@app.get("/api/explore/tables/{table}/columns")
def api_table_columns(table: str):
    try:
        return {"table": table, "columns": db.table_columns(table)}
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e)) from e
    except Exception as e:
        raise HTTPException(status_code=503, detail=str(e)) from e


@app.get("/api/explore/tables/{table}/preview")
def api_table_preview(table: str, limit: int = Query(25, ge=1, le=100)):
    try:
        return {"table": table, "rows": db.table_preview(table, limit)}
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e)) from e
    except Exception as e:
        raise HTTPException(status_code=503, detail=str(e)) from e


@app.get("/")
def index():
    return FileResponse(STATIC / "index.html")


app.mount("/static", StaticFiles(directory=STATIC), name="static")


def run():
    import uvicorn

    host = os.environ.get("HDB_HTTP_HOST", "127.0.0.1")
    port = int(os.environ.get("HDB_HTTP_PORT", "8095"))
    uvicorn.run("app.main:app", host=host, port=port, reload=False)


if __name__ == "__main__":
    run()
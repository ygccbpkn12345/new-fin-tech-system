"""Reconcile public profiles against active securities. One transaction per source batch."""

import hashlib
import json
import logging
import sys
import time
import uuid
from datetime import date
import pymysql
import requests
from services.company_feed import FIELDS, fetch
from services.market_sync import now

PRIMARY = (
    "name",
    "business",
    "sector",
    "industry",
    "segment",
    "csrc",
    "listed",
    "founded",
    "province",
)
COLUMNS = "company_name,main_business,sector,industry,segment,csrc,listed,founded,province,details,content_hash,updated_at"
UPSERT = f"""INSERT INTO company_profile(code,{COLUMNS}) VALUES ({",".join(["%s"] * 13)})
ON DUPLICATE KEY UPDATE {",".join(f"{key}=VALUES({key})" for key in COLUMNS.split(","))}"""


def digest(data):
    return hashlib.sha256(json.dumps(data, sort_keys=True, ensure_ascii=False).encode()).hexdigest()


def normalize(row):
    def clean(value):
        text = str(value).strip() if value is not None else ""
        return None if text in ("", "--", "-") else text

    data = {field: clean(row[source]) for field, source in FIELDS.items()}
    if not all(data[k] for k in PRIMARY[:5]):
        raise ValueError("Incomplete core profile")
    for key in ("listed", "founded"):
        if data[key]:
            data[key] = date.fromisoformat(data[key][:10]).isoformat()
    return data


def changes(symbols, rows, previous):
    indexed = {}
    for row in rows:
        symbol = row["SECUCODE"]
        if symbol not in symbols or symbol in indexed:
            raise ValueError("Unexpected or duplicate security")
        indexed[symbol] = row
    failed = []
    updates = []
    for symbol in symbols:
        try:
            data = normalize(indexed[symbol])
        except (KeyError, ValueError, TypeError):
            failed.append(symbol)
            continue
        fingerprint = digest(data)
        if previous.get(symbol) == fingerprint:
            continue
        details = json.dumps(
            {k: v for k, v in data.items() if k not in PRIMARY}, ensure_ascii=False
        )
        updates.append((symbol[:6], *(data[k] for k in PRIMARY), details, fingerprint, now()))
    return updates, failed


def sync(db, loader=fetch, force=False):
    with db.cursor() as cur:
        cur.execute("SELECT GET_LOCK('new_fin_tech_system.company',0)")
        if cur.fetchone()[0] != 1:
            return
        run = str(uuid.uuid4())
        try:
            cur.execute(
                "UPDATE company_sync SET state='INTERRUPTED',finished_at=%s WHERE state='RUNNING'",
                (now(),),
            )
            cur.execute("""SELECT CONCAT(s.code,'.',s.exchange_code),p.content_hash FROM market_stock s
                LEFT JOIN company_profile p ON p.code=s.code WHERE s.active=TRUE ORDER BY s.code""")
            previous = dict(cur.fetchall())
            symbols = list(previous)
            if not symbols:
                db.commit()
                return
            universe = digest(symbols)
            cur.execute(
                "SELECT started_at,state,universe_hash FROM company_sync ORDER BY started_at DESC LIMIT 1"
            )
            last = cur.fetchone()
            started = now()
            if (
                not force
                and last
                and last[0][:10] == started[:10]
                and last[1] == "COMPLETED"
                and last[2] == universe
                and all(previous.values())
            ):
                db.commit()
                return
            cur.execute(
                """INSERT INTO company_sync(run_id,started_at,state,total_count,processed_count,changed_count,failed_count,universe_hash)
                VALUES (%s,%s,'RUNNING',%s,0,0,0,%s)""",
                (run, started, len(symbols), universe),
            )
            db.commit()
            changed = 0
            failed = []
            for offset in range(0, len(symbols), 60):
                batch = symbols[offset : offset + 60]
                try:
                    updates, missing = changes(batch, loader(batch), previous)
                except (requests.RequestException, KeyError, TypeError, ValueError) as exc:
                    logging.warning("Company batch %s failed: %s", offset, type(exc).__name__)
                    updates, missing = [], batch
                if updates:
                    cur.executemany(UPSERT, updates)
                changed += len(updates)
                failed.extend(missing)
                cur.execute(
                    """UPDATE company_sync SET processed_count=%s,changed_count=%s,failed_count=%s,failed_codes=%s WHERE run_id=%s""",
                    (offset + len(batch), changed, len(failed), ",".join(failed), run),
                )
                db.commit()
                time.sleep(0.15)
            cur.execute(
                "UPDATE company_sync SET state=%s, finished_at=%s WHERE run_id=%s",
                ("PARTIAL" if failed else "COMPLETED", now(), run),
            )
            db.commit()
            print("Company profiles:", len(symbols), "changed:", changed, "failed:", len(failed))
            return len(failed)
        except Exception:
            db.rollback()
            cur.execute(
                "UPDATE company_sync SET state='FAILED',finished_at=%s WHERE run_id=%s",
                (now(), run),
            )
            db.commit()
            raise
        finally:
            db.rollback()
            cur.execute("SELECT RELEASE_LOCK('new_fin_tech_system.company')")


if __name__ == "__main__":
    settings = json.load(sys.stdin)
    if settings["database"] != "new_fin_tech_system" or settings["host"] not in (
        "localhost",
        "127.0.0.1",
    ):
        raise SystemExit("Unexpected database")
    with pymysql.connect(**settings, charset="utf8mb4", connect_timeout=10) as db:
        sys.exit(1 if sync(db) else 0)

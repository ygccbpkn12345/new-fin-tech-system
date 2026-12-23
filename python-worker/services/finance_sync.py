"""Financial statement reconciliation. Atomic, bounded batches and revision-aware discovery."""

from datetime import date, timedelta
import json
import logging
import sys
import uuid
import pymysql
import requests
from services.company_sync import digest
from services.finance_feed import KINDS, changed_symbols, statements
from services.finance_metrics import metrics
from services.market_sync import now

START = "2021-01-01"
COLUMNS = "org_type,currency,notice_date,revised_date,balance_sheet,income_statement,cash_flow,metrics,content_hash,synced_at"
SQL = f"""INSERT INTO financial_report(code,report_date,{COLUMNS}) VALUES ({",".join(["%s"] * 12)})
 ON DUPLICATE KEY UPDATE {",".join(f"{k}=VALUES({k})" for k in COLUMNS.split(","))}"""


def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"), allow_nan=False)


def organize(batch, source):
    tables = {s: {} for s in batch}
    for kind in KINDS:
        for row in source[kind]:
            symbol = row["SECUCODE"]
            day = date.fromisoformat(row["REPORT_DATE"][:10]).isoformat()
            if day < START or day[5:] not in ("03-31", "06-30", "09-30", "12-31"):
                continue
            entry = tables[symbol].setdefault(day, {})
            if kind in entry:
                raise ValueError("Duplicate period")
            entry[kind] = row
    return tables


def reconcile(cur, batch, source):
    updates = []
    failed = []
    for symbol, table in organize(batch, source).items():
        code = symbol[:6]
        cur.execute(
            "SELECT report_date,content_hash,balance_sheet<>'{}',income_statement<>'{}',cash_flow<>'{}' FROM financial_report WHERE code=%s",
            (code,),
        )
        previous = {str(day): (value, flags) for day, value, *flags in cur.fetchall()}
        if not table or not previous.keys() <= table.keys():
            failed.append(symbol)
            continue
        kinds = ("BALANCE", "INCOME", "CASHFLOW")
        if not any(len(period) == 3 for period in table.values()) or any(
            flag and kind not in table[d]
            for d, (_, flags) in previous.items()
            for kind, flag in zip(kinds, flags)
        ):
            failed.append(symbol)
            continue
        for day, period in table.items():
            rows = [period.get(k, {}) for k in kinds]
            currencies = {r.get("CURRENCY") for r in rows if r}
            if len(currencies) != 1 or None in currencies:
                raise ValueError("Missing or inconsistent currency")
            calculated = metrics(day, table)
            fingerprint = digest([period, calculated])
            if day in previous and previous[day][0] == fingerprint:
                continue

            def latest(field):
                return max((r[field][:10] for r in rows if r.get(field)), default=None)

            updates.append(
                (
                    code,
                    day,
                    next(iter(period.values()))["ORG_TYPE"],
                    next(iter(currencies)),
                    latest("NOTICE_DATE"),
                    latest("UPDATE_DATE"),
                    *map(encode, rows),
                    encode(calculated),
                    fingerprint,
                    now(),
                )
            )
    if updates:
        cur.executemany(SQL, updates)
    return len(updates), failed


def sync(db, loader=statements, discover=changed_symbols, force=False):
    with db.cursor() as cur:
        cur.execute("SELECT GET_LOCK('new_fin_tech_system.finance',0)")
        if cur.fetchone()[0] != 1:
            return
        run = str(uuid.uuid4())
        started = now()
        today = date.fromisoformat(started[:10])
        try:
            cur.execute(
                "UPDATE finance_sync SET state='INTERRUPTED',finished_at=%s WHERE state='RUNNING'",
                (started,),
            )
            cur.execute(
                "SELECT started_at,last_full FROM finance_sync WHERE state='COMPLETED' ORDER BY started_at DESC LIMIT 1"
            )
            last = cur.fetchone()
            cur.execute("""SELECT concat(s.code,'.',s.exchange_code),EXISTS(SELECT 1 FROM financial_report f WHERE f.code=s.code)
                           FROM market_stock s WHERE active=TRUE ORDER BY s.code""")
            stocks = dict(cur.fetchall())
            missing = {s for s, v in stocks.items() if not v}
            if not stocks or (not force and not missing and last and last[0][:13] == started[:13]):
                db.commit()
                return
            full = force or not last or not last[1] or today - last[1] >= timedelta(days=30)
            cur.execute(
                """INSERT INTO finance_sync(run_id,started_at,state,total_count,processed_count,changed_count,failed_count,last_full)
                        VALUES (%s,%s,'RUNNING',0,0,0,0,%s)""",
                (run, started, today if full else last[1]),
            )
            db.commit()
            if full:
                pending = sorted(stocks)
            else:
                since = (date.fromisoformat(last[0][:10]) - timedelta(days=2)).isoformat()
                pending = sorted(missing | (stocks.keys() & discover(since)))
            cur.execute(
                "UPDATE finance_sync SET total_count=%s WHERE run_id=%s", (len(pending), run)
            )
            db.commit()
            changed = 0
            errors = []
            for i in range(0, len(pending), 20):
                batch = pending[i : i + 20]
                try:
                    count, failed = reconcile(cur, batch, loader(batch, START))
                    changed += count
                    errors.extend(failed)
                except (requests.RequestException, KeyError, TypeError, ValueError) as exc:
                    db.rollback()
                    logging.warning("Financial batch %s: %s", i, type(exc).__name__)
                    errors.extend(batch)
                cur.execute(
                    """UPDATE finance_sync SET processed_count=%s,changed_count=%s,failed_count=%s,failed_codes=%s WHERE run_id=%s""",
                    (i + len(batch), changed, len(errors), ",".join(errors), run),
                )
                db.commit()
            cur.execute(
                "UPDATE finance_sync SET state=%s,finished_at=%s WHERE run_id=%s",
                ("PARTIAL" if errors else "COMPLETED", now(), run),
            )
            db.commit()
            print(
                "Financial reports:",
                len(pending),
                "issuers,",
                changed,
                "periods changed,",
                len(errors),
                "failed",
            )
            return len(errors)
        except Exception:
            db.rollback()
            cur.execute(
                "UPDATE finance_sync SET state='FAILED',finished_at=%s WHERE run_id=%s",
                (now(), run),
            )
            db.commit()
            raise
        finally:
            db.rollback()
            cur.execute("SELECT RELEASE_LOCK('new_fin_tech_system.finance')")


if __name__ == "__main__":
    settings = json.load(sys.stdin)
    if settings["database"] != "new_fin_tech_system" or settings["host"] not in (
        "localhost",
        "127.0.0.1",
    ):
        raise SystemExit("Unexpected database")
    with pymysql.connect(**settings, charset="utf8mb4", connect_timeout=10) as db:
        sys.exit(1 if sync(db) else 0)

"""End-of-day ingestion: publish a validated universe, then commit per stock."""

from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation
import json
import re
import sys
import uuid

import pymysql
from pypinyin import lazy_pinyin
from services import market_feed

CST = timezone(timedelta(hours=8))
CATALOG = "https://www.cninfo.com.cn/new/data/szse_stock.json"


def now():
    return datetime.now(CST).isoformat(timespec="seconds")


def session_cutoff(clock):
    local = clock.astimezone(CST)
    return local.date() - timedelta(days=int(local.hour < 17))


def latest_session(feed, cutoff):
    days = {date.fromisoformat(r["day"]) for r in feed.history("sh000001", 10)}
    return max(d for d in days if d <= cutoff)


def names(row, aliases):
    code, name = row["code"], row["name"].strip()
    words = lazy_pinyin(name, errors=lambda s: list(re.sub("[^A-Za-z0-9]", "", s)))
    full = "".join(words).upper()
    short = aliases.get(code) or "".join(w[0] for w in words if w)
    return code, row["symbol"][:2].upper(), name, full, short.upper()


def parse_bars(rows, until):
    if not rows:
        raise ValueError("Empty history")
    result = {}
    for r in rows:
        day = date.fromisoformat(r["day"])
        if day > until:
            continue
        o, h, l, c = (Decimal(str(r[key])) for key in ("open", "high", "low", "close"))
        v = int(r["volume"])
        if (
            not all(p.is_finite() for p in (o, h, l, c))
            or not (0 < l <= min(o, c) <= max(o, c) <= h)
            or v < 0
        ):
            raise ValueError("Invalid candle")
        result[day] = (day, o, h, l, c, v)
    if not result:
        raise ValueError("No closed session")
    return sorted(result.values())


def collect(feed, item, last, target):
    symbol = item["symbol"]
    try:
        size = 250 if last is None else min(1023, max(5, (target - last).days + 4))
        candles = parse_bars(feed.history(symbol, size), target)
        if last and candles[0][0] > last:
            raise ValueError("Gap in incremental history")
        if last and candles[-1][0] < last:
            raise ValueError("Outdated history")
        if candles[-1][0] < target and float(item["trade"]) > 0 and int(item["volume"]) > 0:
            raise ValueError("Awaiting latest session")
        # Include the last saved day to pick up end-of-day corrections.
        return item["code"], [r for r in candles if not last or r[0] >= last], None
    except (
        ValueError,
        KeyError,
        TypeError,
        InvalidOperation,
        market_feed.requests.RequestException,
    ) as exc:
        return (
            item["code"],
            [],
            str(exc)[:100] if isinstance(exc, ValueError) else type(exc).__name__,
        )


def write_bars(cur, code, rows, err):
    if err:
        cur.execute("UPDATE market_stock SET sync_error=%s WHERE code=%s", (err, code))
        return
    cur.executemany(
        """INSERT INTO market_daily(code,trade_day,open_price,high_price,low_price,close_price,volume)
        VALUES (%s,%s,%s,%s,%s,%s,%s) ON DUPLICATE KEY UPDATE open_price=VALUES(open_price),
        high_price=VALUES(high_price),low_price=VALUES(low_price),close_price=VALUES(close_price),volume=VALUES(volume)""",
        [(code, *bar) for bar in rows],
    )
    cur.execute(
        "SELECT trade_day FROM market_daily WHERE code=%s ORDER BY trade_day DESC LIMIT 2", (code,)
    )
    days = [row[0] for row in cur.fetchall()]
    cur.execute(
        """UPDATE market_stock SET latest_day=%s,previous_day=%s,synced_at=%s,sync_error=NULL
                WHERE code=%s""",
        (days[0], days[1] if len(days) > 1 else None, now(), code),
    )


def sync(db, feed=market_feed):
    with db.cursor() as cur:
        cur.execute("SELECT GET_LOCK('new_fin_tech_system.market',0)")
        if cur.fetchone()[0] != 1:
            return
        try:
            return run_locked(db, cur, feed)
        finally:
            db.rollback()
            cur.execute("SELECT RELEASE_LOCK('new_fin_tech_system.market')")


def run_locked(db, cur, feed):
    run_id = str(uuid.uuid4())
    cur.execute(
        "UPDATE market_sync SET state='INTERRUPTED',finished_at=%s WHERE state='RUNNING'", (now(),)
    )
    db.commit()
    try:
        target = latest_session(feed, session_cutoff(datetime.now(CST)))
        cur.execute("SELECT code,latest_day,sync_error FROM market_stock WHERE active=TRUE")
        old = {code: (day, err) for code, day, err in cur.fetchall()}
        cur.execute(
            "SELECT latest_day FROM market_sync WHERE state='COMPLETED' ORDER BY latest_day DESC,started_at DESC LIMIT 1"
        )
        done = cur.fetchone()
        if done and done[0] >= target and old and not any(x[1] for x in old.values()):
            print("Already current:", done[0])
            return
        cur.execute(
            """INSERT INTO market_sync(run_id,started_at,state,total_count,processed_count,failed_count,written_rows,latest_day)
                       VALUES (%s,%s,'RUNNING',0,0,0,0,%s)""",
            (run_id, now(), target),
        )
        db.commit()
        stocks = feed.universe()
        if old and len(stocks) < len(old) * 0.97:
            raise ValueError("Universe shrank unexpectedly")
        aliases = {
            r["code"]: r.get("pinyin")
            for r in feed.fetch(CATALOG)["stockList"]
            if r["category"] == "A股"
        }
        if len(set(aliases).intersection(s["code"] for s in stocks)) < len(stocks) * 0.98:
            raise ValueError("Unexpected CNInfo coverage")
        records = [names(s, aliases) for s in stocks]
        cur.execute("UPDATE market_stock SET active=FALSE WHERE active=TRUE")
        cur.executemany(
            """INSERT INTO market_stock(code,exchange_code,stock_name,pinyin,initials,active)
            VALUES (%s,%s,%s,%s,%s,TRUE) ON DUPLICATE KEY UPDATE active=TRUE,
            stock_name=VALUES(stock_name),exchange_code=VALUES(exchange_code),pinyin=VALUES(pinyin),initials=VALUES(initials)""",
            records,
        )
        pending = [
            s
            for s in stocks
            if not old.get(s["code"], (None,))[0] or old[s["code"]][0] < target or old[s["code"]][1]
        ]
        total = len(stocks)
        processed = total - len(pending)
        failed = written = 0
        cur.execute(
            "UPDATE market_sync SET total_count=%s,processed_count=%s WHERE run_id=%s",
            (total, processed, run_id),
        )
        db.commit()

        def load(item):
            return collect(feed, item, old.get(item["code"], (None,))[0], target)

        with ThreadPoolExecutor(max_workers=6) as pool:
            # Bound queued results even when one request is slow.
            for offset in range(0, len(pending), 120):
                for code, rows, err in pool.map(load, pending[offset : offset + 120]):
                    write_bars(cur, code, rows, err)
                    processed += 1
                    written += len(rows)
                    failed += int(bool(err))
                    if processed % 25 == 0 or processed == total:
                        cur.execute(
                            """UPDATE market_sync SET processed_count=%s,failed_count=%s,written_rows=%s
                                  WHERE run_id=%s""",
                            (processed, failed, written, run_id),
                        )
                        db.commit()
        cur.execute(
            "UPDATE market_sync SET state=%s,finished_at=%s WHERE run_id=%s",
            ("PARTIAL" if failed else "COMPLETED", now(), run_id),
        )
        db.commit()
        print(target, total, failed, written)
        return failed
    except Exception:
        db.rollback()
        cur.execute(
            """INSERT INTO market_sync(run_id,started_at,finished_at,state,total_count,processed_count,failed_count,written_rows)
            VALUES (%s,%s,%s,'FAILED',0,0,0,0) ON DUPLICATE KEY UPDATE state='FAILED',finished_at=VALUES(finished_at)""",
            (run_id, now(), now()),
        )
        db.commit()
        raise


if __name__ == "__main__":
    # Only the local Java process supplies the connection, never an HTTP request.
    settings = json.load(sys.stdin)
    if settings["database"] != "new_fin_tech_system" or settings["host"] not in (
        "localhost",
        "127.0.0.1",
    ):
        raise SystemExit("Unexpected market database")
    with pymysql.connect(**settings, charset="utf8mb4", connect_timeout=10) as db:
        sys.exit(1 if sync(db) else 0)

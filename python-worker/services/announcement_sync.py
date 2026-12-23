"""CNINFO public disclosures. Advance the watermark only after every page succeeds."""

from datetime import date, datetime, timedelta
import json
import re
import sys
import time
import uuid

import pymysql
import requests

from services.market_sync import CST, now

URL = "https://www.cninfo.com.cn/new/hisAnnouncement/query"
TYPES = {
    "定期报告": r"年度报告|季度报告|半年度报告|年报摘要|季报摘要|半年报摘要",
    "并购重组": r"重组|收购|资产出售|资产置换|吸收合并|转让.*股权",
    "风险事项": r"风险提示|诉讼|仲裁|处罚|立案|退市|违约|破产|停牌|复牌|冻结|异常波动|警示",
    "股权变动": r"增持|减持|权益变动|控制权|实际控制人|回购|质押|解除限售",
    "经营事项": r"重大|中标|签订.*合同|关联交易|担保|对外投资|募集资金",
    "业绩披露": r"业绩预告|业绩快报",
    "分红融资": r"分红|权益分派|利润分配|发行股票|可转换公司债券|再融资",
    "公司治理": r"董事|股东会|股东大会|监事|章程|高管",
}
MAJOR = {"并购重组", "风险事项", "股权变动", "经营事项", "业绩披露", "分红融资"}
SQL = """INSERT INTO announcement(code,notice_id,title,published,category,major_event,source_type,pdf_path)
 VALUES(%s,%s,%s,%s,%s,%s,%s,%s) ON DUPLICATE KEY UPDATE title=VALUES(title),
 published=VALUES(published),category=VALUES(category),major_event=VALUES(major_event),
 source_type=VALUES(source_type),pdf_path=VALUES(pdf_path)"""


def normalize(row):
    code, key = row["secCode"], row["announcementId"]
    title = re.sub("<[^>]+>", "", row["announcementTitle"]).strip()
    if not title or not re.fullmatch(r"\d{6,24}", key):
        raise ValueError("Invalid announcement")
    category = next((k for k, v in TYPES.items() if re.search(v, title)), "其他")
    if {"010301", "010303", "010305", "010307"}.intersection(
        (row.get("announcementType") or "").split("||")
    ):
        category = "定期报告"
    path = row.get("adjunctUrl") or ""
    if not re.fullmatch(r"finalpage/\d{4}-\d{2}-\d{2}/\d+\.pdf", path, re.I):
        path = None
    day = datetime.fromtimestamp(row["announcementTime"] / 1000, CST).date()
    return (
        code,
        key,
        title,
        day,
        category,
        category in MAJOR,
        row.get("announcementType") or "",
        path,
    )


def fetch(start, end, category, n, stock=""):
    params = dict(
        pageNum=n,
        pageSize=30,
        column="szse",
        tabName="fulltext",
        plate="sz;sh;bj",
        stock=stock,
        searchkey="",
        secid="",
        category=category,
        trade="",
        seDate=f"{start}~{end}",
        sortName="",
        sortType="",
        isHLtitle="true",
    )
    for attempt in range(4):
        try:
            time.sleep(0.2)
            response = requests.post(URL, data=params, timeout=25)
            response.raise_for_status()
            data = response.json()
            if "totalAnnouncement" in data and "announcements" in data:
                return data
        except (requests.RequestException, ValueError):
            if attempt == 3:
                raise
        time.sleep(2**attempt)
    raise ValueError("Invalid CNINFO response")


def stock_groups(active):
    response = requests.get("https://www.cninfo.com.cn/new/data/szse_stock.json", timeout=25)
    response.raise_for_status()
    orgs = {r["code"]: r["orgId"] for r in response.json()["stockList"] if r["code"] in active}
    if active - orgs.keys():
        raise ValueError("Incomplete CNINFO issuer directory")
    keys = sorted(orgs)
    for i in range(0, len(keys), 40):
        group = keys[i : i + 40]
        yield group, ";".join(code + "," + orgs[code] for code in group)


def grouped(start, end, category, active):
    for codes, stock in stock_groups(active):

        def subset(a, b, k, n, stock=stock):
            return fetch(a, b, k, n, stock)

        for rows in pages(start, end, category, subset):
            if any(r["secCode"] not in codes for r in rows):
                raise ValueError("Unexpected stock in CNINFO group")
            yield rows


def pages(start, end, category="", loader=fetch, active=None):
    first = loader(start, end, category, 1)
    total = int(first["totalAnnouncement"])
    if total > 2900 and start < end:
        mid = start + (end - start) // 2
        yield from pages(start, mid, category, loader, active)
        yield from pages(mid + timedelta(days=1), end, category, loader, active)
        return
    if total > 3000:
        if not active:
            raise ValueError("CNINFO group exceeds page limit")
        yield from grouped(start, end, category, active)
        return
    seen = set()
    for n in range(1, (total + 29) // 30 + 1):
        data = first if n == 1 else loader(start, end, category, n)
        rows = data["announcements"] or []
        if len(rows) != min(30, total - (n - 1) * 30):
            raise ValueError("Incomplete disclosure page")
        seen.update((r["secCode"], r["announcementId"]) for r in rows)
        yield rows
    if len(seen) != total:
        raise ValueError("Unstable CNINFO pagination")


def windows(today, last):
    if not last:
        for kind, month, stop in [
            ("ndbg", 1, 6),
            ("yjdbg", 3, 5),
            ("bndbg", 7, 9),
            ("sjdbg", 9, 11),
        ]:
            year = today.year - int(today.month <= month)
            start = date(year, month, 1)
            yield (
                start,
                min(today, date(year, stop + 1, 1) - timedelta(days=1)),
                f"category_{kind}_szsh;",
            )
    start = (last - timedelta(days=2)) if last else today - timedelta(days=6)
    while start <= today:
        end = min(start + timedelta(days=6), today)
        yield start, end, ""
        start = end + timedelta(days=1)


def sync(db, reader=pages):
    run = str(uuid.uuid4())
    started = now()
    today = date.fromisoformat(started[:10])
    with db.cursor() as cur:
        cur.execute("SELECT GET_LOCK('new_fin_tech_system.announcements',0)")
        if cur.fetchone()[0] != 1:
            return
        try:
            cur.execute("UPDATE announcement_sync SET state='INTERRUPTED' WHERE state='RUNNING'")
            cur.execute("SELECT MAX(through_day) FROM announcement_sync WHERE state='COMPLETED'")
            last = cur.fetchone()[0]
            cur.execute("SELECT code FROM market_stock WHERE active=TRUE")
            active = {x[0] for x in cur.fetchall()}
            if not active:
                db.commit()
                return
            cur.execute(
                "INSERT INTO announcement_sync(run_id,started_at,state,processed_count) VALUES(%s,%s,'RUNNING',0)",
                (run, started),
            )
            db.commit()
            count = 0
            for start, end, category in windows(today, last):
                before = count
                for batch in reader(start, end, category, active=active):
                    records = [normalize(r) for r in batch if r["secCode"] in active]
                    if records:
                        cur.executemany(SQL, records)
                        count += len(records)
                        cur.execute(
                            "UPDATE announcement_sync SET processed_count=%s WHERE run_id=%s",
                            (count, run),
                        )
                        db.commit()
                if not last and not category and count == before:
                    raise ValueError("Empty initial announcement feed")
            cur.execute("SELECT DISTINCT code FROM announcement")
            missing = active - {x[0] for x in cur.fetchall()}
            if missing:
                for batch in grouped(today - timedelta(days=90), today, "", missing):
                    records = [normalize(r) for r in batch]
                    cur.executemany(SQL, records)
                    count += len(records)
                cur.execute(
                    "UPDATE announcement_sync SET processed_count=%s WHERE run_id=%s", (count, run)
                )
            cur.execute(
                "UPDATE announcement_sync SET state='COMPLETED',through_day=%s,finished_at=%s WHERE run_id=%s",
                (today, now(), run),
            )
            db.commit()
        except Exception:
            db.rollback()
            cur.execute(
                "UPDATE announcement_sync SET state='FAILED',finished_at=%s WHERE run_id=%s",
                (now(), run),
            )
            db.commit()
            raise
        finally:
            cur.execute("SELECT RELEASE_LOCK('new_fin_tech_system.announcements')")


if __name__ == "__main__":
    settings = json.load(sys.stdin)
    if settings["database"] != "new_fin_tech_system" or settings["host"] not in (
        "localhost",
        "127.0.0.1",
    ):
        raise SystemExit("Unexpected database")
    with pymysql.connect(**settings, charset="utf8mb4", connect_timeout=10) as db:
        sync(db)

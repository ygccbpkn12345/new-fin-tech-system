"""Extract named counterparties only from dated annual-report ranking tables."""

from datetime import datetime
from decimal import Decimal
import json
import logging
import re
import sys
import time
import unicodedata
import uuid

from lxml import html
import pymysql
import requests
from services.market_sync import CST

BASE = "https://money.finance.sina.com.cn"
ANNUAL = re.compile(r"(20\d{2})年年度报告")
EXCLUDE = re.compile("摘要|英文|说明|问询|意见|提示|取消|更正公告|补充公告|披露公告|致歉|翻译")
REPORT_SQL = """SELECT a.code,a.notice_id,a.title,a.published FROM announcement a
 JOIN market_stock s ON s.code=a.code AND s.active=TRUE
 WHERE a.category='定期报告' AND a.title LIKE '%%年年度报告%%'
 ORDER BY a.published DESC,a.notice_id DESC"""


def normalized(value):
    return re.sub(r"\s+", "", unicodedata.normalize("NFKC", value)).upper()


def directory(rows):
    index = {}
    for code, short, legal in rows:
        for name in (short, legal):
            if name:
                key = normalized(name)
                if key in index and index[key] != code:
                    index[key] = None
                else:
                    index[key] = code
    return index


def named(name, index):
    key = normalized(name)
    if not key or re.search(
        r"合计|小计|未披露|未公开|保密|不便披露|豁免|匿名|某公司|实际控制|同一控制|其他客户|其他供应商",
        key,
    ):
        return False
    if re.fullmatch(r"[A-Z0-9_./()-]*(?:公司|集团|企业|银行)[A-Z0-9_./()-]*", key):
        return False
    if key in index and index[key]:
        return True
    return bool(
        re.search(
            r"公司|银行|集团|有限公司|合作社|研究院|委员会|医院|有限合伙|事务所|管理局|电力局|大学|工厂|分厂|经销部|商行|LIMITED|CO\.,?LTD|INC\.|GMBH",
            key,
        )
        and len(key) >= 5
        and not re.fullmatch(
            r"(?:第?[一二三四五A-E1-5]名?|客户|供应商|公司|单位|集团|编号|代号|[()])+", "".join(key)
        )
    )


class AmbiguousRanking(ValueError):
    """Multiple tables or duplicate positions cannot be merged safely."""


def parse_tables(tables, index, issuer):
    edges = {}
    unknown = set()
    for raw in tables:
        rows = html.fromstring(raw).xpath(".//tr")
        if not rows:
            continue
        header = [normalized(v.text_content()) for v in rows[0].xpath("./td|./th")]
        if len(header) < 4 or header[0] not in ("序号", "排名", "名次"):
            continue
        side = "supplier" if "供应商" in header[1] else "customer" if "客户" in header[1] else None
        if not side:
            continue
        metric = "采购" if side == "supplier" else "销售"
        if metric not in header[2] or metric not in header[3] or "占" not in header[3]:
            continue
        for tr in rows[1:]:
            fields = [" ".join(v.text_content().split()) for v in tr.xpath("./td|./th")]
            if len(fields) != len(header) or not re.fullmatch("[1-5]", fields[0]):
                continue
            rank = int(fields[0])
            key = (side, rank)
            name = fields[1]
            if not named(name, index) or len(name) > 255:
                unknown.add(key)
                continue
            code = index.get(normalized(name))
            if code == issuer:
                continue
            number = normalized(fields[3])
            pct = Decimal(number[:-1]) if re.fullmatch(r"\d{1,3}(\.\d{1,4})?%", number) else None
            if pct is not None and pct > 100:
                pct = None
            edge = (side, rank, name, code, pct)
            if key in edges and edges[key] != edge:
                raise AmbiguousRanking("Conflicting annual rankings")
            edges[key] = edge
    return list(edges.values()), len(unknown - edges.keys())


def download(code, year, published):
    page = requests.get(
        f"{BASE}/corp/go.php/vCB_AllBulletin/stockid/{code}/ftype/ndbg.phtml", timeout=(6, 22)
    )
    page.raise_for_status()
    entries = re.findall(
        r"(\d{4}-\d\d-\d\d)&nbsp;\s*<a [^>]*href='(/corp/view/vCB_AllBulletinDetail.php\?stockid=\d+&id=\d+)'>([^<]+)</a>",
        page.content.decode("gb18030", "ignore"),
    )
    for stamp, path, title in entries:
        if (
            f"stockid={code}&" in path
            and f"{year}年年度报告" in title
            and not EXCLUDE.search(title)
            and stamp == str(published)
        ):
            url = BASE + path
            response = requests.get(url, timeout=(8, 35))
            response.raise_for_status()
            raw = response.content.decode("gb18030", "ignore")
            if len(raw) < 50000 or "年度报告" not in raw or "<table" not in raw:
                raise ValueError("Annual report unavailable")
            return url, [
                t
                for t in re.findall(r"<table[^>]*>.*?</table>", raw, re.S)
                if len(t) < 30000 and ("客户" in t or "供应商" in t)
            ]
    raise ValueError("No matching annual report date")


def jobs(cur, refresh=None):
    cur.execute(REPORT_SQL)
    reports = {}
    for code, notice, title, published in cur.fetchall():
        match = ANNUAL.search(title)
        if match and not EXCLUDE.search(title):
            reports.setdefault((code, int(match[1])), (notice, published))
    cur.execute("SELECT issuer,fiscal_year,notice_id,state,checked_at FROM chain_report")
    previous = {
        (code, year): (notice, state, checked)
        for code, year, notice, state, checked in cur.fetchall()
    }
    now = datetime.now(CST).replace(tzinfo=None)
    pending = []
    for key, (notice, published) in reports.items():
        old = previous.get(key)
        if (
            old
            and key not in (refresh or ())
            and (
                (old[0] == notice and old[1] != "FAILED")
                or (now - old[2]).days < 1
                and old[1] == "FAILED"
            )
        ):
            continue
        pending.append((key[0], key[1], notice, published))
    return sorted(
        pending,
        key=lambda j: (
            # Give new reports a turn before retrying unavailable revisions.
            j[:2] in previous,
            previous[j[:2]][2] if j[:2] in previous else datetime.min,
            -j[1],
            -j[3].toordinal(),
            j[0],
        ),
    )


def sync(db, limit=40, loader=download, include=None, refresh=None):
    with db.cursor() as cur:
        cur.execute("SELECT GET_LOCK('new_fin_tech_system.chain',0)")
        if cur.fetchone()[0] != 1:
            return
        try:
            cur.execute(
                "UPDATE chain_sync SET state='INTERRUPTED',finished_at=NOW() WHERE state='RUNNING'"
            )
            cur.execute(
                "SELECT s.code,s.stock_name,p.company_name FROM market_stock s LEFT JOIN company_profile p ON s.code=p.code WHERE s.active=TRUE"
            )
            index = directory(cur.fetchall())
            pending = [j for j in jobs(cur, refresh) if include is None or j[:2] in include][:limit]
            run = str(uuid.uuid4())
            cur.execute("INSERT INTO chain_sync VALUES (%s,NOW(),NULL,'RUNNING',0,0,0)", (run,))
            db.commit()
            failed = total = 0
            for i, (code, year, notice, published) in enumerate(pending, 1):
                try:
                    url, tables = loader(code, year, published)
                    try:
                        edges, unknown = parse_tables(tables, index, code)
                        state = "READY" if edges else "ANONYMOUS" if unknown else "NO_TABLE"
                    except AmbiguousRanking:
                        edges, unknown, state = [], 0, "REVIEW"
                    cur.execute(
                        "SELECT COUNT(*) FROM chain_edge WHERE issuer=%s AND fiscal_year=%s",
                        (code, year),
                    )
                    if cur.fetchone()[0] and not edges and (code, year) not in (refresh or ()):
                        raise ValueError("Existing disclosures not found")
                    cur.execute(
                        """INSERT INTO chain_report VALUES (%s,%s,%s,%s,%s,NOW(),%s,%s)
                        ON DUPLICATE KEY UPDATE notice_id=VALUES(notice_id),published=VALUES(published),source_url=VALUES(source_url),
                        state=VALUES(state),checked_at=NOW(),anonymous_count=VALUES(anonymous_count)""",
                        (code, year, notice, published, url, state, unknown),
                    )
                    cur.execute(
                        "DELETE FROM chain_edge WHERE issuer=%s AND fiscal_year=%s", (code, year)
                    )
                    if edges:
                        cur.executemany(
                            "INSERT INTO chain_edge VALUES (%s,%s,%s,%s,%s,%s,%s)",
                            [(code, year, *edge) for edge in edges],
                        )
                    total += len(edges)
                except (requests.RequestException, ValueError) as exc:
                    db.rollback()
                    logging.warning("Chain %s %s: %s", code, year, type(exc).__name__)
                    failed += 1
                    cur.execute(
                        """INSERT INTO chain_report VALUES (%s,%s,%s,%s,'',NOW(),'FAILED',0)
                         ON DUPLICATE KEY UPDATE checked_at=NOW()""",
                        (code, year, notice, published),
                    )
                cur.execute(
                    "UPDATE chain_sync SET processed=%s,failed=%s,named_count=%s WHERE run_id=%s",
                    (i, failed, total, run),
                )
                db.commit()
                if loader is download:
                    time.sleep(0.45)
            cur.execute(
                "UPDATE chain_sync SET state=%s,finished_at=NOW() WHERE run_id=%s",
                ("PARTIAL" if failed else "COMPLETED", run),
            )
            db.commit()
            print("Annual reports:", len(pending), "named links:", total, "failed:", failed)
        except Exception:
            db.rollback()
            cur.execute(
                "UPDATE chain_sync SET state='FAILED',finished_at=NOW() WHERE state='RUNNING'"
            )
            db.commit()
            raise
        finally:
            cur.execute("SELECT RELEASE_LOCK('new_fin_tech_system.chain')")


if __name__ == "__main__":
    settings = json.load(sys.stdin)
    if settings["database"] != "new_fin_tech_system" or settings["host"] not in (
        "localhost",
        "127.0.0.1",
    ):
        raise SystemExit("Unexpected database")
    with pymysql.connect(**settings, charset="utf8mb4", connect_timeout=10) as db:
        sync(db)

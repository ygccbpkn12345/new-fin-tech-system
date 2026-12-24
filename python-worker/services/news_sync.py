"""Incremental public feeds with independent checkpoints and local issuer tags."""

from datetime import datetime, timedelta
import hashlib
import html
import json
import logging
import re
import sys
import time
import unicodedata
from urllib.parse import urlsplit

import pymysql
import requests
from requests.adapters import HTTPAdapter
from urllib3.util.retry import Retry

from services.market_sync import CST

CHANNELS = {"新浪财经": 2509, "新浪科技": 2515, "中国政府网": None, "国家发改委": None}
ALIASES = {
    "银行": "商业银行|信贷|存款利率|贷款利率|金融机构|银行业",
    "汽车": "新能源车|智能驾驶|车企|整车",
    "电子": "芯片|半导体|集成电路|消费电子",
    "计算机": "人工智能|大模型|云计算|软件|算力",
    "电力设备": "锂电|光伏|风电|储能|动力电池",
    "医药生物": "医疗|药品|创新药|医药|医保",
    "房地产": "楼市|住房|房贷|房企",
    "非银金融": "保险业|证券|资本市场|券商|信托",
    "食品饮料": "白酒|乳业|食品安全|乳制品",
    "通信": "光模块|运营商|5G|6G",
    "交通运输": "铁路|航空|高速公路|航运",
    "机械设备": "机器人|工业母机|工程机械",
    "有色金属": "稀土|铜价|铝价|黄金价格",
    "农林牧渔": "农业|粮食|生猪|种业",
    "公用事业": "电价|电网|电力市场|售电|发电|电力交易",
    "石油石化": "原油|天然气|成品油",
    "家用电器": "家电",
    "传媒": "游戏行业|电影票房",
    "环保": "污染防治|生态环境|碳排放",
}


def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()


def clean(value):
    return " ".join(re.sub("<[^>]*>", "", html.unescape(value or "")).split())


def normalize(row, channel):
    policy = CHANNELS[channel] is None
    url = urlsplit(row["URL"] if policy else row["url"])
    allowed = (
        {"www.gov.cn", "www.ndrc.gov.cn"}
        if policy
        else {"finance.sina.com.cn", "tech.sina.com.cn", "news.sina.com.cn", "cj.sina.com.cn"}
    )
    if url.scheme not in ("https", "http") or url.netloc not in allowed:
        return None
    link = "https://" + url.netloc + url.path
    if policy:
        day = datetime.strptime(row["DOCRELPUBTIME"], "%Y-%m-%d")
        title, summary, source = row["TITLE"], row.get("SUB_TITLE"), channel
    else:
        day = datetime.fromtimestamp(int(row["ctime"]), CST).replace(tzinfo=None)
        title, summary, source = (
            row["title"],
            row.get("intro") or row.get("summary"),
            row.get("media_name") or channel,
        )
    title = clean(title)
    if not title or len(link) > 1024:
        return None
    canonical = re.sub(r"[\W_]+", "", unicodedata.normalize("NFKC", title).casefold())
    return (
        digest(str(day.date()) + canonical),
        digest(link),
        title[:500],
        clean(summary)[:360],
        clean(source)[:120],
        link,
        day,
    )


def collect(session, channel, last):
    lid = CHANNELS[channel]
    if channel == "国家发改委":
        items = []
        for folder in ("tz", "ghxwj"):
            base = f"https://www.ndrc.gov.cn/xxgk/zcfb/{folder}/"
            for page in range(3):
                response = session.get(base + (f"index_{page}.html" if page else ""), timeout=20)
                response.raise_for_status()
                matches = re.findall(
                    r'<a href="\./(\d{6}/t(\d{8})_\d+\.html)"[^>]*title="([^"]+)"',
                    response.content.decode("utf8"),
                )
                if not matches:
                    raise ValueError("Policy listing format changed")
                for path, stamp, title in matches:
                    row = {
                        "TITLE": title,
                        "URL": base + path,
                        "DOCRELPUBTIME": datetime.strptime(stamp, "%Y%m%d").date().isoformat(),
                    }
                    items.append(normalize(row, channel))
                if last and items[-1][-1] < last - timedelta(days=3):
                    break
        return items
    if not lid:
        response = session.get("https://www.gov.cn/zhengce/zuixin/ZUIXINZHENGCE.json", timeout=25)
        response.raise_for_status()
        rows = response.json()
        if not rows:
            raise ValueError("Empty policy list")
        return [v for r in rows if (v := normalize(r, channel))]
    result = []
    boundary = {}
    for page in range(1, 401 if last else (61 if lid == 2509 else 13)):
        if page > 1 and page % 40 == 1:
            boundary = {
                "ctime": int(min(x[-1] for x in result).replace(tzinfo=CST).timestamp()) + 1
            }
        response = session.get(
            "https://feed.mix.sina.com.cn/api/roll/get",
            params=dict(pageid=153, lid=lid, num=50, page=(page - 1) % 40 + 1, **boundary),
            timeout=20,
        )
        response.raise_for_status()
        feed = response.json()["result"]
        if feed["status"]["code"] != 0 or not feed["data"]:
            raise ValueError("Missing feed page")
        batch = [v for r in feed["data"] if (v := normalize(r, channel))]
        if not batch:
            raise ValueError("No valid articles")
        result.extend(batch)
        if last and max(x[-1] for x in batch) < last - timedelta(hours=2):
            break
        time.sleep(0.15)
    else:
        if last:
            raise ValueError("Gap beyond feed window")
    return result


class Linker:
    def __init__(self, stocks):
        self.names = {name: code for code, name, _ in stocks if len(name) >= 3}
        self.sectors = {code: sector for code, _, sector in stocks}
        self.tags = {}
        for sector in set(self.sectors.values()) - {None, "", "综合"}:
            self.tags[sector] = re.compile(
                re.escape(sector) + "|" + ALIASES.get(sector, re.escape(sector))
            )
        self.by_first = {}
        for name in self.names:
            self.by_first.setdefault(name[0], []).append(name)

    def match(self, text):
        codes = {
            self.names[name]
            for char in set(text)
            for name in self.by_first.get(char, ())
            if name in text
        }
        codes.update(
            code for code in re.findall(r"(?<!\d)(\d{6})(?!\d)", text) if code in self.sectors
        )
        sectors = {s for s, p in self.tags.items() if p.search(text)}
        sectors.update(self.sectors[c] for c in codes if self.sectors[c])
        return sorted(codes | sectors)


def persist(cur, channel, items, linker):
    # Both keys are unique: canonical URL and normalized headline on the same day.
    added = 0
    existing = set()
    for offset in range(0, len(items), 500):
        keys = [row[0] for row in items[offset : offset + 500]]
        cur.execute(
            "SELECT id FROM news_item WHERE id IN (" + ",".join(["%s"] * len(keys)) + ")", keys
        )
        existing.update(r[0] for r in cur.fetchall())
    for key, urlhash, title, summary, source, url, day in items:
        if key in existing:
            continue
        tags = linker.match(title + " " + summary)
        kind = (
            "政策"
            if not CHANNELS[channel]
            else "行业"
            if channel == "新浪科技" or "/chanjing/" in url or tags
            else "财经"
        )
        cur.execute(
            """INSERT INTO news_item (id,url_hash,title,summary,source_name,source_url,kind,published)
            VALUES (%s,%s,%s,%s,%s,%s,%s,%s) ON DUPLICATE KEY UPDATE id=id""",
            (key, urlhash, title, summary, source, url, kind, day),
        )
        if cur.rowcount:
            added += 1
            existing.add(key)
            if tags:
                cur.executemany(
                    "INSERT INTO news_link(item_id,tag) VALUES (%s,%s)", [(key, t) for t in tags]
                )
    return added


def sync(db, reader=collect):
    failed = []
    with db.cursor() as cur, requests.Session() as session:
        session.mount(
            "https://",
            HTTPAdapter(
                max_retries=Retry(
                    total=2, backoff_factor=0.6, status_forcelist=[429, 502, 503, 504]
                )
            ),
        )
        cur.execute("SELECT GET_LOCK('new_fin_tech_system.news',0)")
        if cur.fetchone()[0] != 1:
            return []
        try:
            cur.execute(
                "SELECT s.code,s.stock_name,p.sector FROM market_stock s LEFT JOIN company_profile p ON s.code=p.code WHERE s.active=TRUE"
            )
            stocks = cur.fetchall()
            if not stocks or not any(r[2] for r in stocks):
                return []
            linker = Linker(stocks)
            for channel in CHANNELS:
                cur.execute("SELECT watermark FROM news_sync WHERE channel=%s", (channel,))
                last = (cur.fetchone() or (None,))[0]
                db.commit()
                try:
                    items = reader(session, channel, last)
                    if not items:
                        raise ValueError("No valid rows")
                    watermark = max([x[-1] for x in items] + ([last] if last else []))
                    added = persist(cur, channel, items, linker)
                    state = "COMPLETED"
                except Exception as exc:
                    db.rollback()
                    logging.warning("%s: %s", channel, type(exc).__name__)
                    failed.append(channel)
                    state, watermark, added = "FAILED", last, 0
                cur.execute(
                    """INSERT INTO news_sync(channel,watermark,state,checked_at,added) VALUES (%s,%s,%s,%s,%s)
                    ON DUPLICATE KEY UPDATE watermark=VALUES(watermark),state=VALUES(state),checked_at=VALUES(checked_at),added=VALUES(added)""",
                    (channel, watermark, state, datetime.now(CST).replace(tzinfo=None), added),
                )
                db.commit()
        finally:
            cur.execute("SELECT RELEASE_LOCK('new_fin_tech_system.news')")
    return failed


if __name__ == "__main__":
    settings = json.load(sys.stdin)
    if settings["database"] != "new_fin_tech_system" or settings["host"] not in (
        "localhost",
        "127.0.0.1",
    ):
        raise SystemExit("Unexpected database")
    with pymysql.connect(**settings, charset="utf8mb4", connect_timeout=10) as db:
        sys.exit(int(bool(sync(db))))

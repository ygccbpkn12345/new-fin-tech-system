"""Public historical A-share feeds. No API keys, credentials or cookies required."""

from concurrent.futures import ThreadPoolExecutor
import math
import re
import threading
import time
import requests

SINA = "https://vip.stock.finance.sina.com.cn/quotes_service/api/json_v2.php/Market_Center."
KLINE = "https://quotes.sina.cn/cn/api/json_v2.php/CN_MarketDataService.getKLineData"
LOCAL = threading.local()


def fetch(url):
    if not hasattr(LOCAL, "http"):
        LOCAL.http = requests.Session()
    for attempt in range(4):
        try:
            response = LOCAL.http.get(url, timeout=(5, 12))
            response.raise_for_status()
            return response.json()
        except requests.RequestException:
            if attempt == 3:
                raise
            time.sleep(2**attempt)


def universe():
    total = int(fetch(SINA + "getHQNodeStockCount?node=hs_a"))

    def page(n):
        time.sleep(0.3)
        return fetch(SINA + f"getHQNodeData?page={n}&num=80&sort=symbol&asc=1&node=hs_a")

    with ThreadPoolExecutor(4) as pool:
        data = [s for group in pool.map(page, range(1, math.ceil(total / 80) + 1)) for s in group]
    if total < 4000 or len(data) != total or len({s["symbol"] for s in data}) != total:
        raise ValueError(f"Incomplete A-share list: {len(data)}/{total}")
    if not all(
        re.fullmatch(r"(sh|sz|bj)[0-9]{6}", s["symbol"])
        and s["symbol"][2:] == s["code"]
        and s["name"]
        for s in data
    ):
        raise ValueError("Unexpected stock identity")
    if {r["symbol"][:2] for r in data} != {"sh", "sz", "bj"}:
        raise ValueError("Missing exchange")
    return data


def history(symbol, count):
    time.sleep(0.28)
    return fetch(f"{KLINE}?symbol={symbol}&scale=240&ma=no&datalen={count}")

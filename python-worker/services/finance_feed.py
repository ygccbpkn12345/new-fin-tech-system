"""Eastmoney F10 consolidated statements. Keep every non-null source field."""

import time
import threading
import requests
from services.company_feed import URL

TYPES = {"银行": "B", "保险": "I", "证券": "S"}
KINDS = ("INCOME", "BALANCE", "CASHFLOW")
LOCAL = threading.local()


def page(params):
    if not hasattr(LOCAL, "http"):
        LOCAL.http = requests.Session()
    for attempt in range(4):
        try:
            time.sleep(0.18)
            response = LOCAL.http.get(URL, params=params, timeout=(6, 45))
            response.raise_for_status()
            data = response.json()
            if data.get("code") == 9201 and data.get("message") == "返回数据为空":
                return {"data": [], "pages": 1, "count": 0}
            result = data["result"]
            if not result or not result["data"]:
                raise ValueError("Empty F10 response")
            return result
        except (requests.RequestException, KeyError, TypeError, ValueError):
            if attempt == 3:
                raise
            time.sleep(2**attempt)


def query(report, symbols, start, updated=None):
    condition = (
        f"(REPORT_DATE>='{start}')(SECUCODE in (" + ",".join(f'"{s}"' for s in symbols) + "))"
    )
    if updated:
        condition += f"(UPDATE_DATE>='{updated}')"
    params = dict(
        reportName="RPT_F10_FINANCE_" + report,
        columns="ALL",
        pageSize=500,
        filter=condition,
        sortColumns="SECUCODE,REPORT_DATE",
        sortTypes="1,-1",
    )
    result = page(params)
    rows = result["data"]
    for number in range(2, result["pages"] + 1):
        rows.extend(page(dict(params, pageNumber=number))["data"])
    if len(rows) != result["count"] or any(r["SECUCODE"] not in symbols for r in rows):
        raise ValueError("Incomplete or mismatched F10 batch")
    return [{k: v for k, v in r.items() if v is not None} for r in rows]


def changed_symbols(since):
    """Lightweight discovery before refreshing only changed issuers."""
    codes = set()
    for prefix in "GBSI":
        for kind in KINDS:
            params = dict(
                reportName="RPT_F10_FINANCE_" + prefix + kind,
                columns="SECUCODE,REPORT_DATE,UPDATE_DATE",
                pageSize=500,
                filter=f"(UPDATE_DATE>='{since}')",
                sortColumns="SECUCODE,REPORT_DATE",
                sortTypes="1,-1",
            )
            first = page(params)
            rows = first["data"]
            for number in range(2, first["pages"] + 1):
                rows.extend(page(dict(params, pageNumber=number))["data"])
            if len(rows) != first["count"]:
                raise ValueError("Financial update list truncated")
            codes.update(r["SECUCODE"] for r in rows)
    return codes


def statements(symbols, start, loader=query):
    income = loader("GINCOME", symbols, start)
    result = {"INCOME": income}
    for kind in ("BALANCE", "CASHFLOW"):
        result[kind] = loader("G" + kind, symbols, start)
    for org, prefix in TYPES.items():
        group = sorted({r["SECUCODE"] for r in income if r["ORG_TYPE"] == org})
        if not group:
            continue
        for kind in KINDS:
            extra = loader(prefix + kind, group, start)
            by_key = {(r["SECUCODE"], r["REPORT_DATE"]): r for r in result[kind]}
            for r in extra:
                by_key[r["SECUCODE"], r["REPORT_DATE"]] = r
            result[kind] = list(by_key.values())
    return result

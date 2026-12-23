from services.finance_metrics import growth, metrics
from services.finance_feed import statements, KINDS
from services.finance_sync import organize, sync
from unittest.mock import MagicMock
from datetime import date
import pytest


def report(kind="通用", rev=100, profit=20):
    base = {"ORG_TYPE": kind, "CURRENCY": "CNY"}
    return {
        "INCOME": dict(
            base, OPERATE_INCOME=rev, NETPROFIT=profit, PARENT_NETPROFIT=profit, OPERATE_COST=60
        ),
        "BALANCE": dict(
            base,
            TOTAL_ASSETS=200,
            TOTAL_LIABILITIES=100,
            TOTAL_PARENT_EQUITY=100,
            TOTAL_CURRENT_ASSETS=80,
            TOTAL_CURRENT_LIAB=40,
        ),
        "CASHFLOW": dict(base, NETCASH_OPERATE=25),
    }


def test_same_period_growth_and_unannualized_returns():
    prior = report(rev=80, profit=-10)
    table = {"2025-06-30": prior, "2025-12-31": report(rev=300), "2026-06-30": report()}
    table["2025-12-31"]["BALANCE"]["TOTAL_PARENT_EQUITY"] = 60
    m = metrics("2026-06-30", table)
    assert (m["revenueGrowth"], m["profitGrowth"], m["roe"], m["roa"]) == (25, 300, 25, 10)
    assert (
        m["netMargin"],
        m["grossMargin"],
        m["currentRatio"],
        m["leverage"],
        m["cashConversion"],
    ) == (20, 40, 2, 50, 125)
    assert growth(0, 0) is None


def test_missing_and_financial_institution_rules():
    data = report("银行")
    data["INCOME"]["INTEREST_NI"] = 10
    m = metrics("2025-12-31", {"2025-12-31": data})
    assert m["interest"] == 10 and m["revenue"] == 100
    for key in ("roe", "roa", "profitGrowth", "cashConversion", "currentRatio", "grossMargin"):
        assert m[key] is None
    del data["BALANCE"]
    m = metrics("2025-12-31", {"2025-12-31": data})
    assert m["assets"] is None and m["statementCount"] == 2


def test_special_templates_and_key_validation():
    code = "000001.SZ"
    row = dict(SECUCODE=code, REPORT_DATE="2025-12-31", ORG_TYPE="银行")

    def fetch(report, symbols, start):
        assert symbols == [code]
        if report in ("GBALANCE", "GCASHFLOW"):
            return []
        return [dict(row, source=report)]

    data = statements([code], "2021-01-01", fetch)
    for kind in KINDS:
        assert data[kind][0]["source"] == "B" + kind
    data["INCOME"].append(row)
    with pytest.raises(ValueError):
        organize([code], data)


def test_incremental_refresh_intersects_active_and_includes_missing():
    db = MagicMock()
    cur = db.cursor.return_value.__enter__.return_value
    cur.fetchone.side_effect = [(1,), ("2024-01-01", date.today())]
    cur.fetchall.return_value = [("000001.SZ", 1), ("000002.SZ", 0), ("600519.SH", 1)]
    batches = []

    def fetch(batch, start):
        batches.append(batch)
        return {k: [] for k in KINDS}

    assert sync(db, loader=fetch, discover=lambda _: {"000001.SZ", "900000.SH"}) == 2
    assert batches == [["000001.SZ", "000002.SZ"]]

from datetime import date
from decimal import Decimal
from unittest.mock import Mock
import pytest
from services import chain_sync as chain
from services.chain_context import chat_chain


def table(name, role="客户", metric="销售"):
    return f"""<table><tr><td>序号</td><td>{role}名称</td><td>{metric}额（元）</td><td>占年度{metric}总额比例</td></tr>
    <tr><td>1</td><td>{name}</td><td>10000</td><td>68.04％</td></tr>
    <tr><td>2</td><td>第一名</td><td>2</td><td>0.01%</td></tr></table>"""


def test_rankings():
    idx = chain.directory(
        [
            ("300750", "宁德时代", "宁德时代新能源科技股份有限公司"),
            ("000001", "同名", "甲公司"),
            ("000002", "同名", "乙公司"),
        ]
    )
    assert idx["同名"] is None
    customer = table("宁德时代新能源科技股份有限公司")
    rows, n = chain.parse_tables(
        [customer, customer, table("其他科技有限公司", "供应商", "采购")], idx, "300432"
    )
    assert n == 2 and len(rows) == 2
    assert rows[0] == ("customer", 1, "宁德时代新能源科技股份有限公司", "300750", Decimal("68.04"))
    assert rows[1][0] == "supplier" and rows[1][3] is None
    with pytest.raises(chain.AmbiguousRanking):
        chain.parse_tables([customer, table("其他科技有限公司")], idx, "300432")


@pytest.mark.parametrize(
    "name", ["公司3（2025）", "GY25N001C公司", "008-公司", "客户A公司", "第一名", "某公司"]
)
def test_hidden(name):
    assert not chain.named(name, {})


def test_reverse_and_cutoff():
    cur = Mock()
    cur.fetchall.return_value = [
        ("300432", "富临精工", "customer", "宁德时代", 2025, 1, 68.04, date(2026, 4, 29))
    ]
    answer = chat_chain(cur, "300750", "截至2026-05-01的上游供应商")
    sql, args = cur.execute.call_args.args
    assert "published<=%s" in sql and args[-1] == date(2026, 5, 1)
    assert "上游供应商：富临精工" in answer and "占富临精工年度销售额 68.04%" in answer
    assert "尚无匹配" in chat_chain(cur, "300750", "下游客户")
    assert "下游客户：宁德时代" in chat_chain(cur, "300432", "2025年客户")
    assert cur.execute.call_args.args[1][-1] == 2025


def test_incremental_jobs():
    cur = Mock()
    stamp = date(2026, 4, 29)
    title = "2025年年度报告"
    cur.fetchall.side_effect = [
        [(code, "new", title, stamp) for code in ("a", "b", "c", "d", "e")]
        + [("d", "old", title, stamp), ("f", "new", title + "摘要", stamp)],
        [
            ("a", 2025, "new", "READY", chain.datetime.min),
            ("b", 2025, "new", "FAILED", chain.datetime.now(chain.CST).replace(tzinfo=None)),
            ("c", 2025, "new", "FAILED", chain.datetime.min),
            ("d", 2025, "old", "READY", chain.datetime(2026, 4, 30)),
        ],
    ]
    assert chain.jobs(cur) == [(code, 2025, "new", stamp) for code in ("e", "c", "d")]

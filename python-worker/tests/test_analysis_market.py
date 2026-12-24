from datetime import date
from unittest.mock import MagicMock

import pytest
from services import analysis_market
from services.analysis_runner import map_final_state_to_frontend
from services.local_evidence import local_report
from agent.execution_result_node import execution_simulation_node

CODE = "000063"
DAY = "2026-12-21"


@pytest.fixture
def cursor(monkeypatch):
    db = MagicMock()
    cur = db.__enter__.return_value.cursor.return_value.__enter__.return_value
    monkeypatch.setattr(analysis_market, "connection", lambda: db)
    cur.fetchall.return_value = [
        ("中兴通讯", date.fromisoformat(DAY), 100, 106, 99, 105, 1250000),
        ("中兴通讯", date(2026, 12, 18), 99, 101, 98, 100, 1200000),
    ]
    return cur


def test_mysql_evidence_chart_and_deferred_return(cursor, tmp_path):
    market = analysis_market.snapshot(CODE, DAY)
    sql, args = cursor.execute.call_args.args
    assert "trade_day<=%s" in sql and args == (CODE, DAY)
    state = dict(
        mysql_snapshot=market,
        symbol=CODE,
        trade_date=DAY,
        cash=10000,
        final_decision="操作: 买入，仓位: 20%",
    )
    llm = MagicMock()
    llm.invoke.return_value.content = "建议决策：观望，置信度：0.7，依据：均量为999股。"
    for role in ("market_report", "momentum_report"):
        report = local_report(llm, tmp_path, state, role)
        assert "999股" not in report
        assert ("1225000.0 股" if role == "market_report" else "+5.00%") in report
        prompt = llm.invoke.call_args.args[0]
        assert "MySQL" in prompt and "105.0" in prompt and "1250000" in prompt
    result = map_final_state_to_frontend(state, CODE, DAY, data_dir=tmp_path, result_dir=tmp_path)
    stock = result["stock"]
    assert stock["name"] == "中兴通讯"
    assert stock["currentPrice"] == 105 and stock["changePercent"] == 5
    assert stock["volume"] == "1.25 万手"
    assert [row["price"] for row in result["chartData"]] == [100, 105]
    from services.local_evidence import checked_plan

    plan = checked_plan("操作: 观望，仓位: 0%，依据编号：量价。", state)
    assert "1225000.0 股" in plan
    from services.local_evidence import review_focus

    assert "2026-12-18 至 2026-12-21" in review_focus("量价波动", state)
    assert "20%" in review_focus("仓位风险", state, reflection=True)
    assert cursor.execute.call_count == 1
    cursor.fetchone.return_value = None
    assert execution_simulation_node(state)["outcome_unavailable"]
    cursor.fetchone.return_value = (date(2026, 12, 22), 110.25)
    out = execution_simulation_node(state)
    assert out["cash"] == pytest.approx(10100)
    assert "2026-12-22" in out["actual_outcome"]
    assert "trade_day>%s" in cursor.execute.call_args.args[0]


def test_missing_date_and_malformed_code_are_rejected(cursor):
    with pytest.raises(ValueError):
        analysis_market.snapshot("../000063", DAY)
    cursor.execute.assert_not_called()
    with pytest.raises(ValueError, match="MySQL"):
        analysis_market.snapshot(CODE, "2026-12-22")


def test_verified_fundamentals_keep_units_and_date():
    from services.local_evidence import verified_facts

    facts = verified_facts(
        {"bars": [{"close": 1}]},
        "fundamentals_report",
        "统计截止日期,NOTICE_DATE,NETCASH_OPERATE\n2026-09-30,2026-10-27,714970000.0\n",
    )
    assert facts == "2026-09-30 经营现金流净额 714970000.0 元。"


def test_database_mode_requires_project_config(monkeypatch, tmp_path):
    monkeypatch.delenv("ANALYST_MYSQL_PROPERTIES", raising=False)
    with pytest.raises(ValueError, match="未启用"):
        analysis_market.connection()
    props = tmp_path / "database.properties"
    props.write_text("spring.datasource.url=jdbc:mysql://127.0.0.1:3306/other")
    monkeypatch.setenv("ANALYST_MYSQL_PROPERTIES", str(props))
    with pytest.raises(ValueError, match="独立"):
        analysis_market.connection()


def test_guard_against_missing_reason_and_hallucinated_session():
    from services.local_evidence import checked_plan, checked_reflection

    state = {"mysql_snapshot": {}}
    bad = "操作: 买入，仓位: 75%，理由：本期无资料，不参与判断。"
    assert "观望，仓位: 0%" in checked_plan(bad, state)
    good = "操作: 观望，仓位: 0%，理由：量价信号存在分歧。"
    assert checked_plan(good, state) == good
    outcome = "2026-12-22 变化 -1.38%"
    assert "2026-12-23" not in checked_reflection("2026-12-23 变化 -1.38%", outcome)
    assert checked_reflection(outcome, outcome) == outcome


def test_mysql_research_never_loads_csv(cursor, tmp_path, monkeypatch):
    from services import local_evidence

    monkeypatch.setattr(local_evidence, "evidence", lambda *_: pytest.fail("CSV fallback"))
    cursor.fetchall.side_effect = [
        cursor.fetchall.return_value,
        [(date(2026, 12, 1), "股东会决议")],
        [(date(2026, 12, 3), "测试来源", "公司新闻样例")],
        [],
        [],
        [],
        [],
    ]
    cursor.fetchone.side_effect = [
        (date(2026, 9, 30), date(2026, 10, 25), "CNY", '{"revenue":300000000}'),
        ("中兴通讯", "通信", "设备", "通信设备研发"),
        ("通信",),
    ]
    market = analysis_market.research_snapshot(CODE, DAY)
    assert "notice_date<=%s" in cursor.execute.call_args_list[1].args[0]
    calls = cursor.execute.call_args_list
    assert any(
        "FROM announcement" in call.args[0] and "published<=%s" in call.args[0] for call in calls
    )
    news = [call for call in calls if "FROM news_item" in call.args[0]]
    assert news and all(
        "published<DATE_ADD" in call.args[0] and call.args[1][0] == DAY for call in news
    )
    state = dict(mysql_snapshot=market, symbol=CODE, trade_date=DAY)
    model = MagicMock()
    model.invoke.return_value.content = "建议决策：观望，置信度：0.7，依据：资料。"
    for role, token in [
        ("industry_report", "通信设备研发"),
        ("fundamentals_report", "营业收入 3.00亿"),
        ("news_report", "股东会决议"),
    ]:
        assert token in local_report(model, tmp_path, state, role)
    assert "公司新闻样例" in local_report(model, tmp_path, state, "news_report")
    market["news"] = ""
    market["announcements"] = ""
    assert "无匹配新闻" in local_report(model, tmp_path, state, "news_report")
    assert "MA20 10.50" in analysis_market.indicators(list(range(1, 21)))

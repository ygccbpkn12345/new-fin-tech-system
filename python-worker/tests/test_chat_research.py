from datetime import date
from types import SimpleNamespace
from unittest.mock import MagicMock

import pytest
from services import chat_research as research
from services.chat_orchestrator import ChatOrchestrator


@pytest.fixture
def cur(monkeypatch):
    monkeypatch.setenv("ANALYST_MYSQL_PROPERTIES", "test")
    connect = MagicMock()
    monkeypatch.setattr(research, "connection", connect)
    return connect.return_value.__enter__.return_value.cursor.return_value.__enter__.return_value


def test_local_chat_and_followup(cur):
    stock = [("000001", "平安银行")]
    cur.fetchall.side_effect = [
        stock,
        [(date(2026, 1, 5), 11, 13, 10, 12, 800), (date(2025, 12, 31), 10, 11, 9, 10, 500)],
        [],
        stock,
        [],
    ]
    cur.fetchone.return_value = (
        date(2025, 12, 31),
        None,
        "CNY",
        '{"revenue":100000000,"parent":0}',
    )
    agent = ChatOrchestrator([], model_factory=lambda: pytest.fail("unneeded model"))
    first = agent.handle(None, "平安银行实时股价")
    assert "2026-01-05 收盘 12.00" in first.messages[0].content
    assert "+20.00%" in first.messages[0].content
    second = agent.handle(first.conversation_id, "它的2025年报呢")
    assert "归母净利润 0.00亿" in second.messages[0].content
    assert cur.execute.call_args.args[1] == ["000001", "2025-01-01", "2025-12-31", 12]
    assert "请提供" in agent.handle(first.conversation_id, "腾讯的财报").messages[0].content


def test_model_receives_evidence(cur):
    cur.fetchall.return_value = [("600519", "贵州茅台")]
    cur.fetchone.return_value = ("贵州茅台", "白酒生产", "饮料", "白酒", None, None, None)
    model = MagicMock()
    model.invoke.return_value = SimpleNamespace(content="解读结果")
    agent = ChatOrchestrator([], model_factory=lambda: model)
    text = agent.handle(None, "解读贵州茅台的主营业务").messages[0].content
    assert "白酒生产" in model.invoke.call_args.args[0][-1]["content"]
    assert "解读结果" in text


def test_missing_day_and_existing_actions(cur):
    cur.fetchall.return_value = [(date(2025, 1, 2), 1, 1, 1, 1, 0)]
    assert "没有该交易日" in research.quote(cur, "600519", "2025-01-04 行情")
    assert research.lookup("更新行情 600519", []) is None
    assert research.lookup("预测平安银行股价", []) is None


def test_financial_followup_and_disclosures(cur):
    stock = [("000001", "平安银行")]
    cur.fetchall.side_effect = [stock, [("2026-12-23", "股东会决议", "123456")], [], stock]
    cur.fetchone.return_value = (date(2025, 12, 31), None, "CNY", '{"parent":100000000}')
    model = MagicMock()
    model.invoke.return_value = SimpleNamespace(content="解读")
    agent = ChatOrchestrator([], model_factory=lambda: model)
    first = agent.handle(None, "平安银行财报和公告")
    assert "股东会决议" in first.messages[0].content
    assert "定期报告" not in cur.execute.call_args.args[0]
    reply = agent.handle(first.conversation_id, "结合它的2025年报解读盈利能力")
    assert "模型解读" in reply.messages[0].content
    assert "平安银行" in model.invoke.call_args.args[0][-1]["content"]
    assert cur.execute.call_args.args[1] == ["000001", "2025-01-01", "2025-12-31", 12]


def test_preserves_evidence_when_provider_unavailable(cur):
    cur.fetchall.side_effect = [[("000001", "平安银行")], [(date(2026, 1, 5), 11, 13, 10, 12, 800)]]
    model = MagicMock()
    model.invoke.side_effect = TimeoutError()
    agent = ChatOrchestrator([], model_factory=lambda: model)
    result = agent.handle(None, "分析平安银行最新行情").messages[0].content
    assert "模型暂不可用" in result and "收盘 12.00" in result


def test_followup_analysis_then_mysql_task(cur):
    from services.tools.stock_prediction import StockPredictionTool

    stock = [("000001", "平安银行")]
    bars = [(date(2026, 1, 5), 11, 13, 10, 12, 800)]
    cur.fetchall.side_effect = [stock, bars, [], stock, bars, [], [], [], [], [], [], [], stock]
    cur.fetchone.side_effect = [None, None, ("银行",), (date(2026, 1, 5),)]
    start = MagicMock(return_value="test-task")
    model = MagicMock()
    model.invoke.return_value = SimpleNamespace(content="模型观点")
    agent = ChatOrchestrator([StockPredictionTool(start)], model_factory=lambda: model)
    first = agent.handle(None, "平安银行最新行情")
    result = agent.handle(first.conversation_id, "帮我分析一下这个股票")
    text = result.messages[0].content
    assert all(
        label in text
        for label in ["平安银行", "行情中心", "财务中心", "公司研究", "公告中心", "模型观点"]
    )
    start.assert_not_called()
    agent.handle(first.conversation_id, "启动多分析师分析这只股票")
    start.assert_called_once_with("000001", "2026-01-05", None)

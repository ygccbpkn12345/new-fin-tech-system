from datetime import date
from unittest.mock import MagicMock
from services.news_sync import normalize, Linker, persist
from services.news_context import headlines


def test_same_day_dedup_and_source_validation():
    row = {
        "TITLE": "关于 A 股的通知！",
        "DOCRELPUBTIME": "2026-12-21",
        "URL": "https://www.gov.cn/abc.htm?a=1",
    }
    first = normalize(row, "中国政府网")
    other = normalize(
        dict(row, TITLE="关于Ａ股的通知", URL="https://www.gov.cn/other.htm"), "中国政府网"
    )
    assert first[0] == other[0] and first[1] != other[1]
    assert normalize(dict(row, URL="https://www.gov.cn.invalid/a"), "中国政府网") is None
    cur = MagicMock()
    cur.rowcount = 1
    assert persist(cur, "中国政府网", [first, other], Linker([])) == 1


def test_links_and_as_of_context():
    linker = Linker([("600519", "贵州茅台", "食品饮料"), ("000001", "平安银行", "银行")])
    assert linker.match("贵州茅台发布公告") == ["600519", "食品饮料"]
    assert linker.match("银行业最新信息") == ["银行"]
    assert linker.match("代码 60051900") == []
    cur = MagicMock()
    cur.fetchall.side_effect = [
        [],
        [(date(2026, 1, 1), "来源", "行业事项")],
        [],
        [(date(2026, 1, 1), "政府", "政策文件")],
    ]
    result = headlines(cur, "2026-01-02", "000001", "银行")
    assert "银行行业" in result and "银行政策" in result
    for call in cur.execute.call_args_list:
        assert "n.published<DATE_ADD" in call.args[0]
        assert call.args[1][0] == "2026-01-02"

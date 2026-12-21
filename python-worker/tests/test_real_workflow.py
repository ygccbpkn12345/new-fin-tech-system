"""Regression checks for the non-mock analysis path. No inference or external calls."""

import json
import pytest
import utils
from agent.execution_result_node import execution_simulation_node
from services.local_evidence import evidence
from services.weight_validation import KEYS, normalized_weights
from services.analysis_runner import map_final_state_to_frontend
from services.pipeline_service import run_reflection_pipeline


def save(root, folder, content):
    path = root / folder / "000063.csv"
    path.parent.mkdir(exist_ok=True, parents=True)
    path.write_text(content, encoding="utf8")


def test_evidence_uses_disclosure_date_and_includes_end_day(tmp_path):
    save(tmp_path, "news", "Publish Time,Title\n2026-04-03 17:00,known\n2026-04-04 01:00,future\n")
    save(
        tmp_path,
        "fundamentals/Balance Sheet",
        "统计截止日期,NOTICE_DATE,TOTAL_ASSETS\n2025-12-31,2026-04-03,100\n2026-03-31,2026-04-20,200\n",
    )
    news = evidence(tmp_path, "000063", "2026-04-03", "news_report")
    assert "known" in news and "future" not in news
    report = evidence(tmp_path, "000063", "2026-04-03", "fundamentals_report")
    assert "100" in report and "200" not in report
    assert not evidence(tmp_path, "000063", "2026-04-03", "industry_report")


def test_router_validates_and_excludes_missing_reports():
    scores = {role + "_analyst": 0.3 for role in KEYS}
    scores["market_analyst"] = 0.6
    weights = normalized_weights(
        json.dumps(scores), {"industry_report": "本期无资料，不参与判断。"}
    )
    assert weights["industry_analyst"] == 0
    assert weights["market_analyst"] == pytest.approx(0.4)
    assert sum(weights.values()) == pytest.approx(1)
    for value in (None, False, -0.2, float("nan"), "unknown"):
        with pytest.raises(ValueError):
            normalized_weights(json.dumps(dict(scores, news_analyst=value)), {})
    with pytest.raises(ValueError):
        normalized_weights("{}", {})


def test_reflect_on_next_session_only(tmp_path, monkeypatch):
    monkeypatch.setattr(utils, "DATA_DIR", str(tmp_path))
    monkeypatch.setattr(utils, "RESULT_DIR", str(tmp_path / "result"))
    save(
        tmp_path,
        "technical_indicators",
        "date,close\n2026-04-03,100\n2026-04-07,105\n2026-04-08,104\n",
    )
    state = dict(
        final_decision="操作: 买入，仓位: 20%", trade_date="2026-04-03", symbol="000063", cash=10000
    )
    save(tmp_path, "result", "date,pct_change\n2026-04-03,-8\n2026-04-08,-1\n")
    assert execution_simulation_node(state)["outcome_unavailable"]
    save(tmp_path, "result", "date,pct_change\n2026-04-03,-8\n2026-04-07,5\n")
    outcome = execution_simulation_node(state)
    assert outcome["cash"] == 10100
    assert "2026-04-07" in outcome["actual_outcome"]
    assert execution_simulation_node(dict(state, trade_date="2026-04-08"))["outcome_unavailable"]


def test_distinct_manager_final_and_no_invented_fields(tmp_path):
    save(tmp_path, "technical_indicators", "date,close\n2026-04-03,100\n2026-04-07,105\n")
    save(tmp_path, "result", "date,pct_change\n2026-04-07,5\n")
    result = map_final_state_to_frontend(
        dict(
            investment_plan="操作: 买入，仓位: 30%",
            final_decision="操作: 观望，仓位: 20%",
            market_report="**置信度**：0.7",
            industry_report="本期无资料，不参与判断。",
        ),
        "000063",
        "2026-04-07",
        data_dir=tmp_path,
        result_dir=tmp_path / "result",
    )
    assert result["managerDecision"]["branches"][0]["position"] == "30%"
    assert result["finalDecision"]["position"] == "0%"
    assert result["finalDecision"]["riskScore"] is None
    assert result["stock"]["change"] == 5
    assert result["finalDecision"]["confidence"] == 0.7
    assert all(item["historicalWeight"] is None for item in result["routerWeights"])


def test_real_context_loss_never_yields_mock_reflection(monkeypatch):
    monkeypatch.setenv("BACKEND_USE_REAL_MODEL", "true")
    with pytest.raises(RuntimeError):
        run_reflection_pipeline(task_id="absent", stock_code="000063", analysis_date="2026-04-03")


def test_chroma_tokenizer_api_without_remote_model_download():
    from tokenizers import Tokenizer, models

    tokenizer = Tokenizer(models.WordLevel({"[UNK]": 0}, unk_token="[UNK]"))
    tokenizer.enable_truncation(max_length=256)
    tokenizer.enable_padding(pad_id=0, pad_token="[PAD]", length=256)
    assert len(tokenizer.encode("test").ids) == 256

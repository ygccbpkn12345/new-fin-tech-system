"""Opt-in local Qwen integration test for the Worker, without live market calls."""

import json
import os
from pathlib import Path
import shutil
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
WORKER = ROOT / "python-worker"
ROLES = {"market", "news", "fundamentals", "industry", "momentum"}


def validate(result):
    if result["analysisMode"] != "model":
        raise ValueError("Expected real inference")
    analysts = result["analysts"]
    if len(analysts) != 5 or any(
        a["status"] != "completed" or not a["report"].strip() for a in analysts
    ):
        raise ValueError("Incomplete analyst reports")
    for key in ("managerDecision", "riskAssessment"):
        if not result[key]["summary"].strip():
            raise ValueError(f"Missing {key}")
    if not result["finalDecision"]["coreReason"].strip():
        raise ValueError("Missing final report")
    weights = [a["finalWeight"] for a in result["routerWeights"]]
    if len(weights) != 5 or min(weights) < 0 or abs(sum(weights) - 1) > 1e-6:
        raise ValueError("Invalid routing weights")
    if not result["environmentSimulation"]["actualOutcome"].startswith("2026-11-18"):
        raise ValueError("Expected the next trading day")
    reflection = result["reflection"]
    if (
        len(reflection["weightAdjustments"]) != 5
        or len(reflection["roleReflections"]) != 3
    ):
        raise ValueError("Missing reflection outputs")


def main():
    runtime = ROOT / ".runtime"
    runtime.mkdir(exist_ok=True)
    run = Path(tempfile.mkdtemp(prefix="qwen-", dir=runtime))
    print("Isolated run:", run.name, flush=True)
    (run / "result").mkdir()
    shutil.copyfile(WORKER / "result/000063.csv", run / "result/000063.csv")
    config = run / "settings.json"
    config.write_text(
        json.dumps(
            {
                "data_dir": str(WORKER / "data"),
                "data_cache": str(run / "memory"),
                "result": str(run / "result"),
            }
        )
    )
    endpoint = "http://127.0.0.1:18909/v1"
    os.environ.update(
        RUNTIME_CONFIG_PATH=str(config),
        ANALYST_LOCAL_EVIDENCE="true",
        BACKEND_USE_REAL_MODEL="true",
        DEEPSEEK_API_KEY="local",
        DEEPSEEK_BASE_URL=endpoint,
        QUICK_THINK_LLM="Qwen2.5-0.5B-Instruct",
        DEEP_THINK_LLM="Qwen2.5-0.5B-Instruct",
        LLM_TIMEOUT="900",
        LLM_MAX_RETRIES="0",
        NO_PROXY="127.0.0.1,localhost",
        ANONYMIZED_TELEMETRY="False",
        DATA_SOURCE="local_file",
    )
    os.chdir(WORKER)
    sys.path.insert(0, str(WORKER))
    from worker_server import app
    from config import get_config
    from fastapi.testclient import TestClient

    if get_config()["base_url"] != endpoint:
        raise RuntimeError("Expected loopback inference server")
    with TestClient(app) as client:
        response = client.post(
            "/api/analyze/start",
            json={
                "stockCode": "000063",
                "analysisDate": "2026-11-17",
                "dataSource": "local_file",
            },
        )
        response.raise_for_status()
        task = response.json()["taskId"]
        result = client.get(f"/api/analyze/result/{task}").raise_for_status().json()
        for _ in range(1800):
            post = (
                client.get(f"/api/analyze/reflection/{task}").raise_for_status().json()
            )
            if post["status"] not in {"pending", "running"}:
                break
            time.sleep(1)
        if post["status"] != "completed":
            raise RuntimeError(f"Reflection status: {post['status']}")
        result.update(
            reflection=post["reflection"],
            environmentSimulation=post["environmentSimulation"],
        )
        snapshot = client.get(f"/internal/tasks/{task}").raise_for_status().json()
        expected = {r + "_analyst" for r in ROLES} | {
            "router",
            "manager",
            "risk_manager",
            "final_decision",
        }
        if not expected.issubset(snapshot["modules"]):
            raise ValueError("Incomplete module events")
        validate(result)
        from agent.memory import FinancialSituationMemory

        for role in ("router", "manager", "risk", "final"):
            name = role + "_memory"
            db = run / "memory" / "000063" / "test" / name
            memory = FinancialSituationMemory(name, str(db))
            hits = memory.get_memories("Situation Summary", n_matches=1)
            if (
                memory.collection.count() != 1
                or not hits
                or not hits[0]["recommendation"]
            ):
                raise ValueError(f"Missing memory: {name}")
        print("Four independent Chroma collections verified by vector search.")
        print(
            "Verified nine modules, next-session outcome, router and three role reflections."
        )


if __name__ == "__main__":
    main()

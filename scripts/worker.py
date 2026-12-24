"""Start the project worker or run its isolated tests."""

import os
import runpy
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[1]
os.chdir(root / "python-worker")
sys.path.insert(0, os.getcwd())
os.environ.setdefault("BACKEND_USE_REAL_MODEL", "false")
sys.dont_write_bytecode = True
if len(sys.argv) > 1 and sys.argv[1] == "test":
    temp = root / ".runtime" / ("pytest-" + str(os.getpid()))
    temp.parent.mkdir(parents=True, exist_ok=True)
    sys.argv = ["pytest", "tests", "-q", "--basetemp=" + str(temp)]
    runpy.run_module("pytest", run_name="__main__")
else:
    properties = root / ".runtime" / "database.properties"
    if properties.is_file():
        os.environ.setdefault("ANALYST_MYSQL_PROPERTIES", str(properties))
        os.environ.setdefault("DATA_SOURCE", "mysql")
    sys.argv = [
        "uvicorn",
        "worker_server:app",
        "--host",
        "127.0.0.1",
        "--port",
        os.getenv("WORKER_PORT", "8010"),
    ]
    runpy.run_module("uvicorn", run_name="__main__")

"""Make one short inference with the configured Worker chat client."""

import os
import sys
from pathlib import Path

from dotenv import load_dotenv


def main():
    worker = Path(__file__).resolve().parents[1] / "python-worker"
    sys.path.insert(0, str(worker))
    os.chdir(worker)
    load_dotenv(worker / ".env")
    load_dotenv(worker.parent / ".env")
    from services.runtime_config import build_chat_model, get_runtime_api_key

    if not get_runtime_api_key():
        raise SystemExit("Missing model credential")
    client = build_chat_model()
    response = client.invoke(
        "What is 12 + 17? Reply only with the number.", max_tokens=32
    )
    if str(response.content).strip() != "29":
        raise SystemExit("Unexpected model response")
    print("Model check passed:", client.model_name)


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        # SDK errors can include request headers or credential fragments.
        raise SystemExit(f"Model check failed: {type(exc).__name__}") from None

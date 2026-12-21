import json
import math

KEYS = ("market", "news", "fundamentals", "industry", "momentum")


def normalized_weights(raw, state):
    """Validate the full model response before passing weights to downstream roles."""
    data = json.loads(raw.strip().removeprefix("```json").removeprefix("```").removesuffix("```"))
    weights = {}
    for role in KEYS:
        key = role + "_analyst"
        value = data.get(key) if isinstance(data, dict) else None
        if (
            isinstance(value, bool)
            or not isinstance(value, (int, float))
            or not math.isfinite(value)
            or value < 0
        ):
            raise ValueError(f"Invalid routing weight: {key}")
        report = state.get(role + "_report", "")
        weights[key] = 0 if report.startswith("本期无资料，不参与判断") else value
    total = sum(weights.values())
    if not math.isfinite(total) or total <= 0:
        raise ValueError("No valid routing weights")
    return {key: value / total for key, value in weights.items()}

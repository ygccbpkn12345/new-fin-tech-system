"""Exercise the isolated local API. The caller must provide a disposable database."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from math import ceil
from time import perf_counter

import httpx


def run(client, concurrency, count):
    def request(i):
        start = perf_counter()
        mode = i % 5
        if mode == 0:
            title = f"压力测试-{concurrency}-{i}"
            result = client.post("/conversations", json={"title": title})
        else:
            path = [
                "",
                "/conversations?page=1&size=10",
                "/data/datasets?dataType=technical_indicators&size=10",
                "/data/datasets/000063/technical_indicators/rows?page=1&size=100",
                "/data/datasets?size=10",
            ][mode]
            result = client.get(path)
        result.raise_for_status()
        body = result.json()
        assert body["code"] == "OK"
        data = body["data"]
        if mode == 0:
            assert data["title"] == title
        elif mode in (2, 3, 4):
            assert data["items"]
        return (perf_counter() - start) * 1000, data.get("conversationId")

    start = perf_counter()
    with ThreadPoolExecutor(max_workers=concurrency) as pool:
        samples = list(pool.map(request, range(count)))
    elapsed = perf_counter() - start
    times = sorted(t for t, _ in samples)
    ids = {key for _, key in samples if key}
    assert len(ids) == ceil(count / 5)
    print(
        f"{concurrency=} {count=} rps={count / elapsed:.1f} "
        f"p50={times[ceil(count * 0.5) - 1]:.1f}ms p95={times[ceil(count * 0.95) - 1]:.1f}ms "
        f"p99={times[ceil(count * 0.99) - 1]:.1f}ms"
    )
    return ids


if __name__ == "__main__":
    if not __debug__:
        raise SystemExit("Run without -O so isolation and response checks are enabled")
    parser = argparse.ArgumentParser()
    parser.add_argument("--disposable-port", required=True, type=int)
    args = parser.parse_args()
    with httpx.Client(
        base_url=f"http://127.0.0.1:{args.disposable_port}/api/v1",
        trust_env=False,
        timeout=30,
    ) as client:
        before = client.get("/conversations").json()["data"]["total"]
        assert before == 0, "Use an empty test database"
        ids = set()
        for concurrency in (8, 32, 64):
            ids.update(run(client, concurrency, 400))
        assert len(ids) == 240
        assert client.get("/conversations").json()["data"]["total"] == len(ids)
        print("Verified 240 distinct persisted conversations.")

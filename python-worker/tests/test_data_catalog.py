import pytest
from fastapi.testclient import TestClient
from worker_server import app
from services import data_catalog

client = TestClient(app)


@pytest.fixture
def data_paths(tmp_path, monkeypatch):
    paths = {"data_dir": tmp_path / "data", "result": tmp_path / "result"}
    for path in paths.values():
        path.mkdir()
    monkeypatch.setattr(data_catalog, "get_path_config", lambda: paths)
    return paths


def write(paths, folder, code, content):
    path = paths["data_dir"] / folder / f"{code}.csv"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8-sig")
    return path


def test_existing_and_newly_saved_data_are_visible(data_paths):
    path = write(
        data_paths, "technical_indicators", "000063", "date,close\n2025-11-27,10\n2025-11-28,11\n"
    )
    result = client.get("/api/data/datasets", params={"stockCode": "000063"}).json()
    assert result["total"] == 1
    assert result["items"][0]["rowCount"] == 2
    assert result["items"][0]["dateFrom"] == "2025-11-27"
    assert result["items"][0]["dateTo"] == "2025-11-28"
    # Same destination used by the crawler: no registration or restart needed.
    path.write_text("date,close\n2025-12-01,12\n", encoding="utf-8")
    new = client.get("/api/data/datasets").json()["items"][0]
    assert new["rowCount"] == 1 and new["dateTo"] == "2025-12-01"
    assert "savedPath" not in new


def test_inclusive_news_date_filter_pagination_and_source_cells(data_paths):
    write(
        data_paths,
        "news",
        "000063",
        "Publish Time,Title,code\n2025-11-28 09:00:00,早间新闻,000063\n"
        "2025-11-27 09:00:00,旧闻,000063\n2025-11-28 23:59:59,晚间新闻,000063\n",
    )
    params = {"dateFrom": "2025-11-28", "dateTo": "2025-11-28", "size": 1}
    url = "/api/data/datasets/000063/news/rows"
    response = client.get(url, params=params)
    assert response.status_code == 200
    assert response.json()["total"] == 2
    assert response.json()["items"][0]["Title"] == "晚间新闻"
    assert response.json()["items"][0]["code"] == "000063"
    assert client.get(url, params={**params, "page": 2}).json()["items"][0]["Title"] == "早间新闻"
    assert client.get(url, params={**params, "page": 3}).json()["items"] == []


def test_catalog_filters_financial_result_and_bad_files(data_paths):
    write(
        data_paths, "fundamentals/Balance Sheet", "000063", "统计截止日期,总资产\n2025-09-30,100\n"
    )
    write(data_paths, "news", "000001", "Publish Time,Title\n2025-11-28,标题\n")
    (data_paths["result"] / "000063.csv").write_text("date,pct_change\n2025-11-28,1.1\n")
    write(data_paths, "news", "000063", '"unterminated')
    result = client.get("/api/data/datasets", params={"stockCode": "000063"}).json()
    assert result["total"] == 3
    assert next(i for i in result["items"] if i["dataType"] == "news")["errorMessage"]
    filtered = client.get("/api/data/datasets", params={"dataType": "result", "size": 1}).json()
    assert filtered["total"] == 1
    assert filtered["items"][0]["rowCount"] == 1
    assert client.get("/api/data/datasets/000063/news/rows").status_code == 422


@pytest.mark.parametrize(
    "url",
    [
        "/api/data/datasets?stockCode=invalid",
        "/api/data/datasets?dataType=secret",
        "/api/data/datasets?page=0",
        "/api/data/datasets?size=101",
        "/api/data/datasets/000063/news/rows?dateFrom=2025-02-30",
        "/api/data/datasets/000063/news/rows?dateFrom=2025-12-02&dateTo=2025-12-01",
        "/api/data/datasets/000063/secret/rows",
    ],
)
def test_invalid_queries_are_rejected_before_read(data_paths, url):
    assert client.get(url).status_code == 422


def test_missing_data_is_distinguished_from_empty_results(data_paths):
    assert client.get("/api/data/datasets").json()["total"] == 0
    assert client.get("/api/data/datasets/000063/news/rows").status_code == 404


def test_crawler_output_is_available_without_catalog_registration(data_paths):
    import pandas as pd
    from services.market_data_crawler import MarketDataCrawlerService

    frame = pd.DataFrame(
        {
            "date": ["2025-11-27", "2025-11-28"],
            "close": [10.0, 11.0],
            "open": [9.0, 10.0],
            "high": [11.0, 12.0],
            "low": [8.0, 9.0],
            "volume": [100, 120],
        }
    )
    service = MarketDataCrawlerService(
        frame_loader=lambda *args: frame,
        data_dir=data_paths["data_dir"],
        result_dir=data_paths["result"],
        status_provider=lambda _: {},
    )
    result = service.fetch(
        {
            "symbol": "000063",
            "start_date": "2025-11-27",
            "end_date": "2025-11-28",
            "data_source": "tushare",
        }
    )
    assert result["status"] == "ok"
    assert client.get("/api/data/datasets").json()["total"] == 2
    preview = client.get("/api/data/datasets/000063/technical_indicators/rows").json()
    assert preview["total"] == 2 and preview["items"][0]["date"] == "2025-11-28"


def test_catalog_limits_reads_and_invalidates_on_replacement(data_paths, monkeypatch):
    for n in range(12):
        write(
            data_paths,
            "technical_indicators",
            f"{n:06d}",
            "date,price\n2025/01/03,3\n2025/01/01,1\n2025/01/02,2\n",
        )
    reads = []
    original = data_catalog.pd.read_csv

    def track(path, **kwargs):
        reads.append(path)
        return original(path, **kwargs)

    monkeypatch.setattr(data_catalog.pd, "read_csv", track)

    def page():
        return client.get("/api/data/datasets?dataType=technical_indicators&size=10").json()

    first = page()
    assert first["total"] == 12 and len(reads) == 10
    assert first["items"][0]["recentQuotes"] == [
        {"date": "2025-01-02", "price": "2"},
        {"date": "2025-01-03", "price": "3"},
    ]
    assert page() == first and len(reads) == 10
    reads[0].write_text("date,current_price\n2025-01-04,4\n")
    assert page()["items"][0]["recentQuotes"] == [{"date": "2025-01-04", "current_price": "4"}]
    assert len(reads) == 11


def test_chart_cache_refresh_and_filter_isolation(data_paths, monkeypatch):
    path = write(data_paths, "technical_indicators", "000063", "date,close\n2025-01-01,1\n")
    url = "/api/data/datasets/000063/technical_indicators/rows?size=100"
    calls = []
    original = data_catalog.read_frame

    def track(path):
        calls.append(path)
        return original(path)

    monkeypatch.setattr(data_catalog, "read_frame", track)
    for _ in range(2):
        assert client.get(url).json()["items"][0]["close"] == "1"
    assert len(calls) == 1
    assert client.get(url + "&dateFrom=2025-02-01").json()["total"] == 0
    path.write_text("date,close\n2025-01-02,20\n")
    assert client.get(url).json()["items"][0]["close"] == "20"
    path.unlink()
    assert client.get(url).status_code == 404

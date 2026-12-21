"""Read-only catalogue of the CSV files used by analysis and collection."""

from datetime import date, datetime, timezone
import re
from functools import lru_cache

import pandas as pd
from fastapi import HTTPException
from config import get_path_config

TYPES = {
    "technical_indicators": ("技术行情", "technical_indicators", "date"),
    "news": ("新闻", "news", "Publish Time"),
    "fundamentals_balance": ("资产负债表", "fundamentals/Balance Sheet", "统计截止日期"),
    "fundamentals_income": ("利润表", "fundamentals/Income Statement", "统计截止日期"),
    "fundamentals_cashflow": ("现金流量表", "fundamentals/Cash Flow Statement", "统计截止日期"),
    "result": ("涨跌幅", "", "date"),
}


def location(code, data_type):
    if not re.fullmatch(r"[0-9]{6}", code) or data_type not in TYPES:
        raise HTTPException(422, "股票代码或数据类型无效")
    paths = get_path_config()
    root = paths["result"] if data_type == "result" else paths["data_dir"] / TYPES[data_type][1]
    path = root / f"{code}.csv"
    if not path.resolve().is_relative_to(root.resolve()):
        raise HTTPException(422, "资料路径无效")
    return path


def read_frame(path):
    try:
        # Preserve leading zeros, empty cells and source precision for display.
        return pd.read_csv(path, encoding="utf-8-sig", dtype=str, keep_default_na=False)
    except FileNotFoundError:
        raise HTTPException(404, "尚无此类数据，请先抓取或上传")
    except (OSError, UnicodeError, ValueError, pd.errors.ParserError):
        raise HTTPException(422, "数据文件无法解析，请检查 CSV 格式")


def date_values(frame, data_type):
    column = TYPES[data_type][2]
    # All supported date fields begin with a calendar date, including news timestamps.
    if column not in frame:
        return pd.Series("", index=frame.index, dtype=str)
    values = frame[column].str.slice(0, 10).str.replace("/", "-", regex=False)
    return (
        pd.to_datetime(values, format="mixed", errors="coerce").dt.strftime("%Y-%m-%d").fillna("")
    )


@lru_cache(maxsize=2048)
def _summary(path, kind, version):
    # Include the file identity and nanosecond timestamps in the cache key.
    count, first, last = 0, None, None
    latest = {}
    with pd.read_csv(
        path, encoding="utf-8-sig", dtype=str, keep_default_na=False, chunksize=10000
    ) as chunks:
        for frame in chunks:
            count += len(frame)
            dates = date_values(frame, kind)
            dates = dates[dates != ""]
            if dates.empty:
                continue
            first = min(first, dates.min()) if first else dates.min()
            last = max(last, dates.max()) if last else dates.max()
            if kind == "technical_indicators":
                recent = dates.drop_duplicates(keep="last").sort_values().tail(2)
                for idx, day in recent.items():
                    row = frame.loc[idx]
                    latest[day] = {
                        "date": day,
                        **{
                            key: row[key]
                            for key in ("close", "current_price", "price")
                            if key in row
                        },
                    }
                latest = {day: latest[day] for day in sorted(latest)[-2:]}
    result = dict(rowCount=count, dateFrom=first, dateTo=last)
    if kind == "technical_indicators":
        result["recentQuotes"] = list(latest.values())
    return result


def catalogue(stock_code=None, data_type=None, page=1, size=20):
    if stock_code:
        location(stock_code, data_type or "news")
    if data_type and data_type not in TYPES:
        raise HTTPException(422, "不支持的数据类型")
    paths = get_path_config()
    items = []
    for kind, (label, folder, _) in TYPES.items():
        if data_type and kind != data_type:
            continue
        root = paths["result"] if kind == "result" else paths["data_dir"] / folder
        for path in root.glob(f"{stock_code or '*'}.csv"):
            code = path.stem
            if not re.fullmatch(r"[0-9]{6}", code) or (stock_code and code != stock_code):
                continue
            try:
                stat = path.stat()
            except FileNotFoundError:
                continue
            item = {
                "stockCode": code,
                "dataType": kind,
                "label": label,
                "fileName": path.name,
                "sizeBytes": stat.st_size,
                "updatedAt": datetime.fromtimestamp(stat.st_mtime, timezone.utc).isoformat(),
                "rowCount": None,
                "dateFrom": None,
                "dateTo": None,
                "errorMessage": None,
            }
            items.append((stat.st_mtime_ns, code, kind, item, stat))
    items.sort(key=lambda entry: entry[:3], reverse=True)
    selected = []
    for _, code, kind, item, stat in items[(page - 1) * size : page * size]:
        path = location(code, kind)
        try:
            version = (stat.st_ino, stat.st_size, stat.st_mtime_ns, stat.st_ctime_ns)
            item.update(_summary(path, kind, version))
        except (OSError, UnicodeError, ValueError, pd.errors.ParserError):
            item["errorMessage"] = "数据文件无法解析，请检查 CSV 格式"
        selected.append(item)
    return {"items": selected, "total": len(items), "page": page, "size": size}


def preview(code, data_type, date_from=None, date_to=None, page=1, size=20):
    try:
        for value in (date_from, date_to):
            if value and date.fromisoformat(value).isoformat() != value:
                raise ValueError()
        if date_from and date_to and date_from > date_to:
            raise ValueError()
    except ValueError:
        raise HTTPException(422, "日期范围无效")
    path = location(code, data_type)
    if (
        data_type == "technical_indicators"
        and not date_from
        and not date_to
        and page == 1
        and size == 100
    ):
        try:
            stat = path.stat()
        except FileNotFoundError:
            raise HTTPException(404, "尚无此类数据，请先抓取或上传") from None
        if stat.st_size <= 1024 * 1024:
            version = (stat.st_ino, stat.st_size, stat.st_mtime_ns, stat.st_ctime_ns)
            return _chart_page(path, code, version)
    return _read_page(path, code, data_type, date_from, date_to, page, size)


@lru_cache(maxsize=32)
def _chart_page(path, code, version):
    # Cache only the fixed chart request. Arbitrary filters must not fill the cache.
    return _read_page(path, code, "technical_indicators", None, None, 1, 100)


def _read_page(path, code, data_type, date_from, date_to, page, size):
    frame = read_frame(path)
    dates = date_values(frame, data_type)
    mask = pd.Series(True, index=frame.index)
    if date_from:
        mask &= dates >= date_from
    if date_to:
        mask &= (dates != "") & (dates <= date_to)
    frame = frame.loc[mask]
    # Newest records first, while leaving each source cell unchanged.
    column = TYPES[data_type][2]
    sort_keys = dates + frame[column].str.slice(10) if column in frame else dates
    order = sort_keys.loc[mask].sort_values(ascending=False, kind="stable").index
    frame = frame.loc[order]
    return {
        "stockCode": code,
        "dataType": data_type,
        "columns": list(frame.columns),
        "items": frame.iloc[(page - 1) * size : page * size].to_dict(orient="records"),
        "total": len(frame),
        "page": page,
        "size": size,
    }

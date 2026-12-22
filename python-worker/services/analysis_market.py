"""Read a bounded point-in-time snapshot from the project database."""

from datetime import date
import os
from pathlib import Path
import re
import pymysql


def connection():
    path = os.getenv("ANALYST_MYSQL_PROPERTIES")
    if not path:
        raise ValueError("未启用 MySQL 行情，请使用本地 Qwen 启动脚本")
    settings = dict(
        line.split("=", 1)
        for line in Path(path).read_text(encoding="utf-8-sig").splitlines()
        if line.startswith("spring.datasource.") and "=" in line
    )
    url = settings["spring.datasource.url"].split("?")[0]
    if url != "jdbc:mysql://127.0.0.1:19307/new_fin_tech_system":
        raise ValueError("需要新项目独立 MySQL 实例")
    return pymysql.connect(
        host="127.0.0.1",
        port=19307,
        database="new_fin_tech_system",
        user=settings["spring.datasource.username"],
        password=settings["spring.datasource.password"],
        charset="utf8mb4",
        connect_timeout=5,
        read_timeout=10,
    )


def validate(code, day):
    if not re.fullmatch("[0-9]{6}", code) or date.fromisoformat(day).isoformat() != day:
        raise ValueError("股票代码或日期无效")


def snapshot(code, day):
    validate(code, day)
    with connection() as db, db.cursor() as cur:
        cur.execute(
            """SELECT s.stock_name,d.trade_day,d.open_price,d.high_price,d.low_price,d.close_price,d.volume
        FROM market_daily d JOIN market_stock s ON d.code=s.code
        WHERE d.code=%s AND d.trade_day<=%s ORDER BY d.trade_day DESC LIMIT 39""",
            (code, day),
        )
        rows = cur.fetchall()
    if not rows or rows[0][1].isoformat() != day:
        raise ValueError("MySQL 中没有该交易日的行情")
    return {
        "name": rows[0][0],
        "bars": [
            dict(
                date=d.isoformat(),
                open=float(o),
                high=float(h),
                low=float(l),
                close=float(c),
                volume=int(v),
            )
            for _, d, o, h, l, c, v in reversed(rows)
        ],
    }


def outcome(code, day, close):
    validate(code, day)
    with connection() as db, db.cursor() as cur:
        cur.execute(
            """SELECT trade_day,close_price FROM market_daily
        WHERE code=%s AND trade_day>%s ORDER BY trade_day LIMIT 1""",
            (code, day),
        )
        row = cur.fetchone()
    return (row[0].isoformat(), (float(row[1]) / close - 1) * 100) if row else (None, None)

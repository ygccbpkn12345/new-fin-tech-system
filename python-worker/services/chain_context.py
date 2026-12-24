"""Reporting perspective matters: a supplier's revenue share is not buyer spend."""

from datetime import datetime
import re
from services.market_sync import CST


def relationships(cur, code, day, year=None, side=None):
    sql = """SELECT e.issuer,s.stock_name,e.side,e.partner,e.fiscal_year,e.position_no,e.share_pct,r.published
        FROM chain_edge e JOIN chain_report r ON e.issuer=r.issuer AND e.fiscal_year=r.fiscal_year
        JOIN market_stock s ON s.code=e.issuer
        WHERE (e.issuer=%s OR e.partner_code=%s) AND r.published<=%s"""
    args = [code, code, day]
    if year:
        sql += " AND e.fiscal_year=%s"
        args.append(year)
    cur.execute(sql + " ORDER BY e.fiscal_year DESC,r.published DESC,e.issuer,e.position_no", args)
    groups = {"up": [], "down": []}
    for issuer, reporter, role, partner, fiscal, rank, pct, stamp in cur.fetchall():
        own = issuer == code
        supplier = role == "supplier"
        direction = "up" if own == supplier else "down"
        if side and side != direction or len(groups[direction]) >= 5:
            continue
        label = "上游供应商" if direction == "up" else "下游客户"
        share = (
            f"，占{reporter}年度{'采购' if supplier else '销售'}额 {float(pct):g}%"
            if pct is not None
            else ""
        )
        groups[direction].append(
            f"{label}：{partner if own else reporter}（{reporter} {fiscal} 年报，{stamp} 披露，第 {rank} 大{'供应商' if supplier else '客户'}{share}）"
        )
    return "\n".join(groups["up"] + groups["down"])


def chat_chain(cur, code, text):
    up = bool(re.search("上游|供应商|供货商", text))
    down = bool(re.search("下游|客户", text))
    year = re.search(r"(?<!\d)(20\d{2})\s*年(?!\d+月)", text)
    day = datetime.now(CST).date()
    match = re.search(r"(20\d\d)[年./-](\d{1,2})[月./-](\d{1,2})", text)
    if match:
        try:
            day = min(day, datetime(*map(int, match.groups())).date())
        except ValueError:
            return "请检查截止日期。"
    facts = relationships(
        cur,
        code,
        day,
        int(year[1]) if year else None,
        None if up == down else "up" if up else "down",
    )
    return (
        (facts + "\n每个方向最多展示五条，历史披露不代表当前仍有交易。")
        if facts
        else "尚无匹配的具名年报关系，不能据此认定没有往来。"
    )

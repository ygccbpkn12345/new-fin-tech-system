"""Bounded public headlines for chat and point-in-time analyst snapshots."""


def headlines(cur, day, code=None, sector=None, mode="all"):
    result = []

    def read(label, tag, policy, days, limit, exclude=None):
        sql = """SELECT n.published,n.source_name,n.title FROM news_item n
        WHERE n.published<DATE_ADD(%s,INTERVAL 1 DAY) AND n.published>=DATE_SUB(%s,INTERVAL %s DAY)"""
        args = [day, day, days]
        sql += " AND n.kind='政策'" if policy else " AND n.kind<>'政策'"
        if tag:
            sql += " AND EXISTS (SELECT 1 FROM news_link l WHERE l.item_id=n.id AND l.tag=%s)"
            args.append(tag)
        if exclude:
            sql += " AND NOT EXISTS (SELECT 1 FROM news_link l WHERE l.item_id=n.id AND l.tag=%s)"
            args.append(exclude)
        if mode == "industry" and not tag:
            sql += " AND n.kind='行业'"
        cur.execute(sql + " ORDER BY n.published DESC,n.id LIMIT %s", (*args, limit))
        for stamp, source, title in cur.fetchall():
            result.append(f"{label} · {str(stamp)[:10]} · {source}：{title[:130]}")

    if mode != "policy":
        if code and mode != "industry":
            read("公司新闻", code, False, 14, 3)
        if sector:
            read(f"{sector}行业", sector, False, 14, 3, code if mode != "industry" else None)
        elif not code:
            read("行业新闻" if mode == "industry" else "财经新闻", None, False, 14, 5)
    if mode in ("all", "policy"):
        if code:
            read("公司相关政策", code, True, 180, 2)
        if sector or not code:
            read(f"{sector or '全国'}政策", sector, True, 180, 3, code)
    return "\n".join(result)


def chat_news(cur, code, text):
    from datetime import datetime
    from services.market_sync import CST
    from services.news_sync import ALIASES
    import re

    mode = "all"
    if ("政策" in text or "新规" in text) and not re.search("新闻|资讯|快讯", text):
        mode = "policy"
    elif "政策" not in text and re.search("新闻|资讯|快讯", text):
        mode = "industry" if "行业新闻" in text else "news"
    sector = None
    if code:
        cur.execute("SELECT sector FROM company_profile WHERE code=%s", (code,))
        sector = (cur.fetchone() or (None,))[0]
    else:
        cur.execute("SELECT DISTINCT sector FROM company_profile")
        sectors = sorted((s for (s,) in cur.fetchall() if s and s != "综合"), key=len, reverse=True)
        sector = next((s for s in sectors if s in text), None)
        if not sector:
            sector = next((s for s, p in ALIASES.items() if re.search(p, text)), None)
    day = datetime.now(CST).date()
    match = re.search(r"(20[0-9]{2})[年./-]([0-9]{1,2})[月./-]([0-9]{1,2})", text)
    if match:
        try:
            day = min(day, datetime(*map(int, match.groups())).date())
        except ValueError:
            return "新闻截止日期无效。"
    return (
        headlines(cur, day, code, sector, mode)
        or "查询范围内无匹配资料（新闻近14天，政策近180天）。"
    )

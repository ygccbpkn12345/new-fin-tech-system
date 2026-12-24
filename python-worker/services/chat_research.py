"""Read-only, bounded company evidence for conversation turns."""

from datetime import date, datetime, timedelta
from services.market_sync import CST
import json
import logging
import os
import re

import pymysql

from services.analysis_market import connection
from services.news_context import chat_news
from services.chain_context import chat_chain

TOPICS = {
    "行情中心": r"行情|股价|价格|收盘|开盘|涨跌|成交量|最高价|最低价|多少钱|现价|报价|涨了|跌了|走势|K线|实时|盘中|交易日|涨幅|跌幅",
    "财务中心": r"财报|报表|业绩|中报|EPS|财务|营收|营业收入|利润|资产|负债|现金流|年报|季报|半年报|季度|毛利率|净利率|ROE|ROA|每股收益|盈利",
    "公司研究": r"主营|基本面|基本信息|是做啥|业务|公司研究|做什么|干什么|行业|公司资料|公司信息|公司简介|介绍|上市时间|成立时间|上市日期|公司概况",
    "新闻与政策": r"新闻|政策|资讯|快讯|要闻|舆情|新规",
    "产业链研究": r"产业链|供应链|上游|下游|供应商|供货商|客户",
    "公告中心": r"公告|重大事项|披露|PDF|原文|股东会|减持|增持|分红|回购|重组",
}
CODE = re.compile(r"(?<!\d)\d{6}(?!\d)")
DAY = re.compile(r"(20\d\d)[年./-](\d{1,2})[月./-](\d{1,2})日?")
PERIODS = {
    "03-31": "一季报|一季度|Q1",
    "06-30": "半年报|中报|二季度|上半年|Q2",
    "09-30": "三季报|三季度|Q3",
    "12-31": "年报|年度报告|全年|四季度|Q4",
}


def topics(text):
    return [k for k, v in TOPICS.items() if re.search(v, text, re.I)]


def symbols(cur, text):
    codes = CODE.findall(text)
    if codes:
        if len(set(codes)) > 3:
            return []
        cur.execute(
            "SELECT code,stock_name FROM market_stock WHERE active=1 AND code IN ("
            + ",".join(["%s"] * len(codes))
            + ")",
            codes,
        )
        rows = list(cur.fetchall())
        return rows if len(rows) == len(set(codes)) else []
    tokens = [
        s
        for s in re.findall("[A-Za-z]{3,}", text.upper())
        if s not in {"ROE", "ROA", "PDF", "EPS", "GDP"}
    ]
    sql = "SELECT code,stock_name FROM market_stock WHERE active=1 AND (LOCATE(stock_name,%s)>0"
    args = [text]
    for token in tokens[:3]:
        sql += " OR initials=%s OR pinyin=%s"
        args.extend([token, token])
    cur.execute(sql + ") ORDER BY LENGTH(stock_name) DESC LIMIT 5", args)
    rows = []
    for code, name in cur.fetchall():
        if not any(name in other for _, other in rows):
            rows.append((code, name))
    if not rows and any(word in text for word in ("茅台", "宁德", "中兴", "比亚迪")):
        for alias, name in {
            "茅台": "贵州茅台",
            "宁德": "宁德时代",
            "中兴": "中兴通讯",
            "比亚迪": "比亚迪",
        }.items():
            if alias in text:
                cur.execute(
                    "SELECT code,stock_name FROM market_stock WHERE active=1 AND stock_name=%s",
                    (name,),
                )
                rows.extend(cur.fetchall())
    return rows


def quote(cur, code, text):
    sql = "SELECT trade_day,open_price,high_price,low_price,close_price,volume FROM market_daily WHERE code=%s"
    args = [code]
    if "昨天" in text:
        text = (datetime.now(CST).date() - timedelta(days=1)).isoformat() + text
    match = DAY.search(text)
    if match:
        try:
            requested = date(*map(int, match.groups()))
        except ValueError:
            return "日期无效，请按 YYYY-MM-DD 输入。"
        sql += " AND trade_day<=%s"
        args.append(requested)
    count = re.search(r"近(\d{1,2})(?:个交易日|天|日)", text)
    n = min(20, max(1, int(count[1]))) if count else (5 if "走势" in text else 1)
    cur.execute(sql + " ORDER BY trade_day DESC LIMIT %s", (*args, max(20, n + 1)))
    rows = cur.fetchall()
    if not rows or (match and rows[0][0] != requested):
        return "没有该交易日的日线记录。"
    lines = ["日线行情（非盘中实时，价格单位为元）"]
    for i, (day, o, h, l, c, v) in enumerate(rows[:n]):
        prev = rows[i + 1][4] if i + 1 < len(rows) else None
        change = f"，较前收盘 {((c - prev) / prev):+.2%}" if prev else ""
        lines.append(
            f"{day} 收盘 {c:.2f}{change}，开 {o:.2f}，高 {h:.2f}，低 {l:.2f}，成交 {v:,} 股"
        )
    from services.analysis_market import indicators

    technical = indicators([float(row[4]) for row in reversed(rows)])
    if technical:
        lines.append(technical)
    if re.search("今天|今日", text) and rows[0][0] != datetime.now(CST).date():
        lines.insert(0, "今日尚无已入库日线，以下为最近交易日记录。")
    return "\n".join(lines)


def finance(cur, code, text):
    sql = "SELECT report_date,notice_date,currency,metrics FROM financial_report WHERE code=%s"
    args = [code]
    if "去年" in text:
        text = str(datetime.now(CST).year - 1) + text
    year = re.search(r"(?<!\d)20\d{2}(?!\d)", text)
    if year:
        sql += " AND report_date BETWEEN %s AND %s"
        args.extend([year[0] + "-01-01", year[0] + "-12-31"])
    for suffix, pattern in PERIODS.items():
        if re.search(pattern, text, re.I):
            sql += " AND MONTH(report_date)=%s"
            args.append(int(suffix[:2]))
            break
    cur.execute(sql + " ORDER BY report_date DESC LIMIT 1", args)
    row = cur.fetchone()
    if not row:
        return "未找到对应报告期，未用其他期间替代。"
    return format_finance(row)


def format_finance(row):
    day, notice, currency, raw = row
    m = json.loads(raw)
    lines = [f"报告期 {day}（年初至期末累计，{currency}），披露 {notice or '未知'}"]
    for fields, unit, scale in [
        (
            {
                "revenue": "营业收入",
                "parent": "归母净利润",
                "profit": "净利润",
                "operating": "经营现金流净额",
                "assets": "期末资产",
                "debt": "期末负债",
            },
            "亿",
            1e8,
        ),
        (
            {
                "revenueGrowth": "营收同比",
                "profitGrowth": "归母净利润同比",
                "roe": "ROE（未年化）",
                "roa": "ROA",
                "leverage": "资产负债率",
                "grossMargin": "毛利率",
                "netMargin": "净利率",
            },
            "%",
            1,
        ),
        ({"eps": "每股收益"}, "元", 1),
    ]:
        values = [
            f"{label} {m[key] / scale:,.2f}{unit}"
            for key, label in fields.items()
            if m.get(key) is not None
        ]
        if values:
            lines.append("，".join(values))
    return "\n".join(lines)


def profile(cur, code, text):
    cur.execute(
        "SELECT company_name,main_business,industry,segment,listed,founded,province FROM company_profile WHERE code=%s",
        (code,),
    )
    row = cur.fetchone()
    if not row:
        return "尚无公司资料。"
    name, business, industry, segment, listed, founded, province = row
    return f"{name} · {province or '地区未披露'}\n行业：{industry} / {segment}\n成立：{founded or '未知'}，上市：{listed or '未知'}\n主营业务：{business[:600]}"


def notices(cur, code, text):
    sql = "SELECT a.published,CONCAT(s.stock_name,' ',a.title),a.notice_id FROM announcement a JOIN market_stock s ON s.code=a.code WHERE s.active=1"
    args = []
    if code:
        sql += " AND a.code=%s"
        args.append(code)
    # A request for the latest disclosures is independent of a historical financial period.
    if re.search("最新(的)?公告|近期(的)?公告|最近(的)?公告", text):
        text = "最新公告"
    if "重大事项" in text:
        sql += " AND major_event=1"
    if re.search("定期报告|财报原文|财报公告|财报PDF|年报|季报|季度报告|年度报告", text, re.I):
        sql += " AND category='定期报告'"
    if "半年报" in text:
        sql += " AND LOCATE('半年度报告',title)>0"
    elif "年报" in text:
        sql += " AND LOCATE('年度报告',title)>0 AND LOCATE('半年度报告',title)=0"
    for word in re.findall("20[0-9]{2}|减持|增持|分红|回购|重组|股东会|季度报告|年度报告", text)[
        :3
    ]:
        sql += " AND LOCATE(%s,title)>0"
        args.append(word)
    cur.execute(sql + " ORDER BY published DESC,notice_id DESC LIMIT 5", args)
    return (
        "\n".join(
            f"{day} {title} /api/v1/announcements/{key}/pdf" for day, title, key in cur.fetchall()
        )
        or "本地没有匹配公告。"
    )


READERS = dict(zip(TOPICS, [quote, finance, profile, chat_news, chat_chain, notices]))


def market_summary(cur):
    cur.execute("""SELECT d.trade_day, COUNT(*), SUM(d.close_price>p.close_price),
        SUM(d.close_price<p.close_price), SUM(d.close_price=p.close_price)
        FROM market_stock s JOIN market_daily d ON s.code=d.code AND s.latest_day=d.trade_day
        JOIN market_daily p ON s.code=p.code AND s.previous_day=p.trade_day
        WHERE s.active=1 AND s.latest_day=(SELECT MAX(latest_day) FROM market_stock WHERE active=1)
        GROUP BY d.trade_day""")
    row = cur.fetchone()
    if not row:
        return "行情中心暂无可比较的日线。"
    day, count, up, down, flat = row
    return f"【行情中心】{day} 日线（非盘中实时）\n有前收盘价的 {count} 只股票中，上涨 {up} 只，下跌 {down} 只，平盘 {flat} 只。"


def prediction_arguments(text, history):
    """Resolve explicit task requests without inventing a ticker or a trading date."""
    if (
        not os.getenv("ANALYST_MYSQL_PROPERTIES")
        or not re.search("多分析师|启动分析|股票预测|预测股价", text)
        or re.search("不要|不用|取消|什么是|如何使用", text)
    ):
        return None
    with connection() as db, db.cursor() as cur:
        matches = symbols(cur, text)
        if not matches and not CODE.search(text) and re.search("这只|这个股票|该股|它", text):
            last = next((m.content for m in reversed(history) if m.role == "assistant"), "")
            codes = re.findall(r"^.*?（([0-9]{6})）$", last.split("【模型解读】")[0], re.M)
            if len(codes) == 1:
                matches = symbols(cur, codes[0])
        args = {}
        if len(matches) == 1:
            args["stockCode"] = matches[0][0]
        explicit = DAY.search(text)
        if explicit:
            args["analysisDate"] = date(*map(int, explicit.groups())).isoformat()
        elif "stockCode" in args and not re.search("昨天|上周|上月|20[0-9]{2}年", text):
            cur.execute(
                "SELECT MAX(trade_day) FROM market_daily WHERE code=%s", (args["stockCode"],)
            )
            latest = cur.fetchone()[0]
            if latest:
                args["analysisDate"] = latest.isoformat()
        return args


def lookup(text, history):
    if not os.getenv("ANALYST_MYSQL_PROPERTIES") or re.search(
        "预测|爬取|抓取|同步行情|更新行情|更新数据|多分析师|启动分析|回测", text
    ):
        return None
    if re.search("什么是|怎么算|什么意思|是什么意思|如何计算", text) and not CODE.search(text):
        return None
    kinds = topics(text)
    if (
        re.search("行业新闻|行业政策", text)
        and "公司研究" in kinds
        and not re.search("主营|公司研究|业务", text)
    ):
        kinds.remove("公司研究")
    if not kinds and re.search("分析|综合解读", text) and not re.search("推荐|买入|卖出", text):
        kinds = list(TOPICS)
    previous = [m.content for m in history[-10:] if m.role == "user"]
    inherited = False
    follow = bool(
        previous
        and re.search(
            "综合分析|分析一下|怎么看|它|这家|那|呢|同比|去年|20[0-9]{2}年|为什么|解读", text
        )
    )
    if (
        not re.search("大盘|全市场|涨跌家数|A股整体|市场整体", text, re.I)
        and not kinds
        and not follow
        and not CODE.search(text)
        and len(text) > 12
    ):
        return None
    try:
        with connection() as db, db.cursor() as cur:
            if "新闻与政策" in kinds and re.search("全市场|全国", text) and not CODE.search(text):
                return "【新闻与政策】\n" + chat_news(cur, None, text)
            if re.search("全市场|大盘|A股整体|市场整体|涨跌家数", text, re.I) and not CODE.search(
                text
            ):
                if "公告中心" in kinds:
                    return "【公告中心】\n" + notices(cur, None, text)
                if not DAY.search(text):
                    return market_summary(cur)
            stocks = symbols(cur, text)
            if not stocks and CODE.search(text):
                return "请核对六位 A 股代码，每次最多查询三家公司。"
            if not stocks and previous and (kinds or follow):
                remainder = text
                for pattern in TOPICS.values():
                    remainder = re.sub(pattern, "", remainder, flags=re.I)
                remainder = re.sub(
                    r"谁|主要|分别|伙伴|哪些|相关|近期|股票|个股|标的|结合|根据|基于|从|上述|上面|该股|该|这只股票|这只|银行股|能力|评估|评价|如何看待|怎么看|比较|对比|说明什么|进行|详细|具体|综合|一下子|可以|再|请你|帮我|请问|查询|查看|一下|最新|最近|目前|今天|现在|去年|今年|上次|公司|这家|这个|多少|如何|怎么样|情况|表现|数据|分析|解读|同比|增长|为什么|看看|给我|还有|近|交易|第|[一二三四年月日天个它他她那呢的了吗呀啊是有和再看说]",
                    "",
                    remainder,
                )
                if not re.search(r"[a-zA-Z一-龥]", remainder):
                    last = next((m.content for m in reversed(history) if m.role == "assistant"), "")
                    prior = re.findall(r"^.*?（([0-9]{6})）$", last.split("【模型解读】")[0], re.M)
                    if prior:
                        stocks = symbols(cur, " ".join(prior))
                        inherited = True
                    elif "请提供股票" not in last:
                        stocks = symbols(cur, previous[-1])
            if not stocks and "新闻与政策" in kinds:
                return "【新闻与政策】\n" + chat_news(cur, None, text)
            if not stocks:
                return (
                    "请提供股票全称或六位代码，例如“平安银行最近的收盘价”。"
                    if kinds and not re.search("什么是|怎么算|含义|是什么意思", text)
                    else None
                )
            if len(stocks) > 3 or (
                len(stocks) > 1
                and not inherited
                and not CODE.search(text)
                and any(name not in text for _, name in stocks)
            ):
                return "匹配到多家公司，请用六位股票代码指定。"
            if not kinds:
                if re.search("推荐|买入|卖出", text) or ("分析" in text and not inherited):
                    return None
                kinds = (
                    next((topics(old) for old in reversed(previous) if topics(old)), [])
                    or list(TOPICS)[:3]
                )
            if inherited and not topics(text) and not re.search("20[0-9]{2}|去年|最新|今天", text):
                text = previous[-1] + " " + text
            parts = []
            for code, name in stocks:
                parts.append(f"{name}（{code}）")
                for kind in kinds:
                    parts.append(f"【{kind}】\n" + READERS[kind](cur, code, text))
            return "\n\n".join(parts)
    except (pymysql.MySQLError, OSError, ValueError, KeyError):
        logging.warning("Local chat evidence unavailable")
        return "本地研究库暂时无法读取，请检查 MySQL 服务及同步状态。" if kinds else None

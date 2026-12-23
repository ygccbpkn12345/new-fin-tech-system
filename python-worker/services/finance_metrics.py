"""Cumulative, unannualized metrics. Percentages are percentage points."""

from decimal import Decimal


def ratio(value, base):
    if value is None or base is None or base <= 0:
        return None
    return float(round(Decimal(str(value)) * 100 / Decimal(str(base)), 4))


def growth(value, base):
    if value is None or not base:
        return None
    return ratio(Decimal(str(value)) - Decimal(str(base)), abs(Decimal(str(base))))


def revenue(row):
    return row.get("TOTAL_OPERATE_INCOME", row.get("OPERATE_INCOME"))


def metrics(day, table):
    item = table[day]
    b, i, c = (item.get(k, {}) for k in ("BALANCE", "INCOME", "CASHFLOW"))
    previous = str(int(day[:4]) - 1)

    def comparable(period, key):
        raw = table.get(period, {}).get(key, {})
        current = item.get(key, {})
        return (
            raw
            if raw.get("CURRENCY") == current.get("CURRENCY")
            and raw.get("ORG_TYPE") == current.get("ORG_TYPE")
            else {}
        )

    prior = comparable(previous + day[4:], "INCOME")
    opening = comparable(previous + "-12-31", "BALANCE")
    rev = revenue(i)
    profit = i.get("NETPROFIT")
    parent = i.get("PARENT_NETPROFIT")
    assets = b.get("TOTAL_ASSETS")
    debt = b.get("TOTAL_LIABILITIES")
    ocf = c.get("NETCASH_OPERATE")

    def average(key):
        start, end = opening.get(key), b.get(key)
        if start is None or end is None or min(start, end) <= 0:
            return None
        return (Decimal(str(start)) + Decimal(str(end))) / 2

    industrial = i.get("ORG_TYPE") == "通用"
    cost = i.get("OPERATE_COST")
    sales = i.get("OPERATE_INCOME")
    current = b.get("TOTAL_CURRENT_LIAB")
    liquid = b.get("TOTAL_CURRENT_ASSETS")
    return dict(
        statementCount=len(item),
        revenue=rev,
        profit=profit,
        parent=parent,
        assets=assets,
        debt=debt,
        operating=ocf,
        investing=c.get("NETCASH_INVEST"),
        financing=c.get("NETCASH_FINANCE"),
        revenueGrowth=growth(rev, revenue(prior)),
        profitGrowth=growth(parent, prior.get("PARENT_NETPROFIT")),
        roe=ratio(parent, average("TOTAL_PARENT_EQUITY")),
        roa=ratio(profit, average("TOTAL_ASSETS")),
        grossMargin=ratio(sales - cost, sales)
        if industrial and sales and cost is not None
        else None,
        netMargin=ratio(profit, rev),
        leverage=ratio(debt, assets),
        currentRatio=round(liquid / current, 4)
        if industrial and current and current > 0 and liquid is not None
        else None,
        cashConversion=ratio(ocf, profit) if industrial else None,
        eps=i.get("BASIC_EPS"),
        interest=i.get("INTEREST_NI"),
    )

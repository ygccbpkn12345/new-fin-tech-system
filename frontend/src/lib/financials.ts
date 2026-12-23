export const measures: Record<string, [string, string]> = {
  revenue: ["营业总收入", "亿元"],
  parent: ["归母净利润", "亿元"],
  profit: ["净利润", "亿元"],
  operating: ["经营现金流净额", "亿元"],
  investing: ["投资现金流净额", "亿元"],
  financing: ["筹资现金流净额", "亿元"],
  assets: ["总资产", "亿元"],
  debt: ["总负债", "亿元"],
  interest: ["利息净收入", "亿元"],
  eps: ["基本每股收益", "元/股"],
  revenueGrowth: ["营收同比", "%"],
  profitGrowth: ["归母净利润同比", "%"],
  netMargin: ["净利率", "%"],
  grossMargin: ["毛利率", "%"],
  roe: ["净资产收益率", "%"],
  roa: ["总资产收益率", "%"],
  leverage: ["资产负债率", "%"],
  currentRatio: ["流动比率", "倍"],
  cashConversion: ["经营净现金流 / 净利润", "%"],
};
export const labels: Record<string, Record<string, string>> = {
  balance: {
    MONETARYFUNDS: "货币资金",
    CASH_DEPOSIT_PBC: "现金及存放央行款项",
    DEPOSIT_INTERBANK: "存放同业款项",
    ACCOUNTS_RECE: "应收账款",
    INVENTORY: "存货",
    TOTAL_CURRENT_ASSETS: "流动资产合计",
    LOAN_ADVANCE: "发放贷款及垫款",
    FIXED_ASSET: "固定资产",
    INTANGIBLE_ASSET: "无形资产",
    GOODWILL: "商誉",
    TOTAL_NONCURRENT_ASSETS: "非流动资产合计",
    TOTAL_ASSETS: "资产总计",
    SHORT_LOAN: "短期借款",
    ACCOUNTS_PAYABLE: "应付账款",
    ACCEPT_DEPOSIT: "吸收存款",
    LONG_LOAN: "长期借款",
    TOTAL_CURRENT_LIAB: "流动负债合计",
    TOTAL_NONCURRENT_LIAB: "非流动负债合计",
    TOTAL_LIABILITIES: "负债合计",
    TOTAL_PARENT_EQUITY: "归母股东权益",
    MINORITY_EQUITY: "少数股东权益",
    TOTAL_EQUITY: "股东权益合计",
  },
  income: {
    TOTAL_OPERATE_INCOME: "营业总收入",
    OPERATE_INCOME: "营业收入",
    INTEREST_NI: "利息净收入",
    FEE_COMMISSION_NI: "手续费及佣金净收入",
    TOTAL_OPERATE_COST: "营业总成本",
    OPERATE_COST: "营业成本",
    SALE_EXPENSE: "销售费用",
    MANAGE_EXPENSE: "管理费用",
    RESEARCH_EXPENSE: "研发费用",
    FINANCE_EXPENSE: "财务费用",
    INVEST_INCOME: "投资收益",
    OPERATE_PROFIT: "营业利润",
    TOTAL_PROFIT: "利润总额",
    INCOME_TAX: "所得税费用",
    NETPROFIT: "净利润",
    PARENT_NETPROFIT: "归母净利润",
    DEDUCT_PARENT_NETPROFIT: "扣非归母净利润",
  },
  cash: {
    SALES_SERVICES: "销售商品、提供劳务收到的现金",
    TOTAL_OPERATE_INFLOW: "经营活动现金流入",
    TOTAL_OPERATE_OUTFLOW: "经营活动现金流出",
    NETCASH_OPERATE: "经营活动现金流量净额",
    CONSTRUCT_LONG_ASSET: "购建长期资产支付的现金",
    TOTAL_INVEST_INFLOW: "投资活动现金流入",
    TOTAL_INVEST_OUTFLOW: "投资活动现金流出",
    NETCASH_INVEST: "投资活动现金流量净额",
    TOTAL_FINANCE_INFLOW: "筹资活动现金流入",
    TOTAL_FINANCE_OUTFLOW: "筹资活动现金流出",
    NETCASH_FINANCE: "筹资活动现金流量净额",
    CCE_ADD: "现金及现金等价物净增加额",
    BEGIN_CCE: "期初现金及现金等价物",
    END_CCE: "期末现金及现金等价物",
  },
};
export function scaled(value: number | null | undefined, key: string) {
  return value == null
    ? null
    : measures[key][1] === "亿元"
      ? value / 1e8
      : value;
}
export function display(value: number | null | undefined, key: string) {
  const n = scaled(value, key);
  return n == null
    ? "—"
    : n.toLocaleString("zh-CN", {
        minimumFractionDigits: 2,
        maximumFractionDigits: Math.abs(n) < 0.01 ? 5 : 2,
      });
}

<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, errorText } from "../api";
import type { FinanceDetail, FinanceHistory, FinanceSummary } from "../types";
import { measures, labels, display } from "../lib/financials";
import FinancialTrend from "../components/FinancialTrend.vue";
const route = useRoute(),
  router = useRouter();
const code = computed(() => String(route.params.code || "000001"));
const search = ref(""),
  error = ref(""),
  busy = ref(false),
  data = ref<FinanceHistory>(),
  detail = ref<FinanceDetail>(),
  period = ref("");
const metric = ref("revenue"),
  peerMetric = ref("revenue"),
  showAll = ref(false);
const tabs = { balance: "资产负债表", income: "利润表", cash: "现金流量表" };
const tab = ref<keyof typeof tabs>("balance");
const current = computed(() =>
  data.value?.history.find((r) => r.period === period.value),
);
const history = computed(
  () =>
    data.value?.history
      .filter(
        (r) =>
          r.period <= period.value &&
          r.period.slice(4) === period.value.slice(4) &&
          r.currency === current.value?.currency &&
          r.orgType === current.value?.orgType,
      )
      .reverse() || [],
);
const selected = computed(() => detail.value?.[tab.value] || {});
const lineItems = computed(() =>
  Object.entries(labels[tab.value]).filter(([k]) => selected.value[k] != null),
);
const peers = computed(() =>
  [
    ...(current.value ? [current.value] : []),
    ...(detail.value?.peers || []),
  ].sort(
    (a, b) =>
      (b.metrics[peerMetric.value] ?? -Infinity) -
      (a.metrics[peerMetric.value] ?? -Infinity),
  ),
);
const metrics = computed(() =>
  Object.keys(measures).filter((k) =>
    history.value.some((r) => r.metrics[k] != null),
  ),
);
function name(day: string) {
  return (
    day.slice(0, 4) +
    " " +
    (
      {
        "03": "一季报",
        "06": "半年报",
        "09": "三季报",
        "12": "年报",
      } as Record<string, string>
    )[day.slice(5, 7)]
  );
}
let req = 0,
  lookup = 0;
async function load() {
  const id = ++req;
  busy.value = true;
  error.value = "";
  data.value = undefined;
  detail.value = undefined;
  period.value = "";
  try {
    const info = await api.finance(code.value);
    if (id !== req) return;
    data.value = info;
    period.value =
      info.history.find((r) => r.period === route.query.period)?.period ||
      info.history[0]?.period ||
      "";
    if (period.value) await loadReport();
  } catch (e) {
    if (id === req) error.value = errorText(e);
  } finally {
    if (id === req) busy.value = false;
  }
}
watch(() => [code.value, route.query.period], load, { immediate: true });
async function loadReport() {
  const id = ++req;
  busy.value = false;
  error.value = "";
  detail.value = undefined;
  showAll.value = false;
  if (!metrics.value.includes(metric.value))
    metric.value = metrics.value[0] || "revenue";
  if (!metrics.value.includes(peerMetric.value)) peerMetric.value = "revenue";
  try {
    const d = await api.reportPeriod(code.value, period.value);
    if (id === req) detail.value = d;
  } catch (e) {
    if (id === req) error.value = errorText(e);
  }
}
async function suggest(
  q: string,
  done: (v: { value: string; code: string }[]) => void,
) {
  const id = ++lookup;
  try {
    const items = (await api.marketStocks(q, 1)).items;
    if (id === lookup)
      done(
        items.map((s) => ({
          code: s.stockCode,
          value: s.stockCode + " · " + s.stockName,
        })),
      );
  } catch (e) {
    if (id === lookup) {
      done([]);
      error.value = errorText(e);
    }
  }
}
function choose(item: Record<string, unknown>) {
  search.value = "";
  void router.push("/finance/" + item.code);
}
function amount(n: number | string) {
  return typeof n === "number"
    ? n.toLocaleString("zh-CN", { maximumFractionDigits: 6 })
    : n;
}
function value(row: FinanceSummary, k: string) {
  return display(row.metrics[k], k);
}
const peerColumns = computed(() => [
  ...new Set([
    peerMetric.value,
    "revenue",
    "parent",
    "roe",
    "netMargin",
    "leverage",
  ]),
]);
</script>
<template>
  <section class="finance">
    <div class="page-heading">
      <div>
        <div class="eyebrow">FINANCIAL STATEMENTS</div>
        <h1>财务中心</h1>
      </div>
      <el-autocomplete
        v-model="search"
        :fetch-suggestions="suggest"
        clearable
        highlight-first-item
        placeholder="搜索股票代码、名称或拼音"
        @select="choose"
      />
    </div>
    <el-alert v-if="error" type="error" :closable="false" :title="error"
      ><el-button @click="load">重试</el-button></el-alert
    >
    <el-skeleton v-if="busy" animated :rows="8" />
    <p v-if="data?.sync && data.sync.state !== 'COMPLETED'" class="notice">
      财报同步 {{ data.sync.processed }} / {{ data.sync.total }} 家 · 失败
      {{ data.sync.failed }} 家，部分报告可能尚未更新。
      <button @click="load">刷新</button>
    </p>
    <el-empty v-if="data && !current" description="暂无该公司已入库的财报" />
    <template v-if="current && data">
      <div class="banner">
        <div>
          <h2>
            {{ current.name }} <small>{{ code }}</small>
          </h2>
          <RouterLink
            :to="{
              path: '/announcements',
              query: { q: code, category: '定期报告' },
            }"
            >财报原文 ↗</RouterLink
          >　<RouterLink :to="'/company/' + code"
            >{{ data.segment }} · 公司档案 ↗</RouterLink
          >
        </div>
        <div>
          <el-select v-model="period" aria-label="报告期" @change="loadReport"
            ><el-option
              v-for="p in data.history"
              :key="p.period"
              :value="p.period"
              :label="name(p.period)"
          /></el-select>
          <p>
            披露 {{ current.notice || "—" }} · {{ current.orgType }}报表 ·
            {{ current.currency }}
          </p>
        </div>
      </div>
      <p v-if="current.metrics.statementCount !== 3" class="notice">
        本期仅收录 {{ current.metrics.statementCount }} 张报表，缺失项无法计算。
      </p>
      <div class="highlights">
        <button
          v-for="k in ['revenue', 'parent', 'operating', 'roe']"
          :key="k"
          :class="{ active: metric === k }"
          :disabled="!metrics.includes(k)"
          @click="metric = k"
        >
          {{ measures[k][0]
          }}<strong
            >{{ value(current, k) }} <small>{{ measures[k][1] }}</small></strong
          >
          <span v-if="k === 'parent' || k === 'revenue'"
            >同比
            {{
              display(
                current.metrics[
                  k === "parent" ? "profitGrowth" : "revenueGrowth"
                ],
                "profitGrowth",
              )
            }}{{
              current.metrics[
                k === "parent" ? "profitGrowth" : "revenueGrowth"
              ] != null
                ? "%"
                : ""
            }}</span
          >
          <span v-else>{{
            k === "roe" ? "期初期末平均权益" : "年初至报告期末"
          }}</span>
        </button>
      </div>
      <article class="panel">
        <div class="top">
          <h3>历年同期趋势</h3>
          <el-select v-model="metric" aria-label="趋势指标"
            ><el-option
              v-for="k in metrics"
              :key="k"
              :label="measures[k][0]"
              :value="k"
          /></el-select>
        </div>
        <p class="note">
          {{ name(period).slice(5) }} · 截至 {{ period }} ·
          仅展示同一报表类型的可用同期数据
        </p>
        <FinancialTrend :periods="history" :metric="metric" />
        <details>
          <summary>查看历年财务指标与计算口径</summary>
          <div class="scroll">
            <table>
              <thead>
                <tr>
                  <th>指标</th>
                  <th v-for="p in history" :key="p.period">{{ p.period }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="k in metrics" :key="k">
                  <td>
                    <button @click="metric = k">
                      {{ measures[k][0] }}（{{ measures[k][1] }}）
                    </button>
                  </td>
                  <td v-for="p in history" :key="p.period">
                    {{ value(p, k) }}
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <p class="note">
            利润表和现金流量表按年初至报告期末累计，资产负债表按期末。同比采用差额除以上年同期绝对值，基数为零时不计算。净资产收益率采用归母净利润除以年初与期末归母权益均值，总资产收益率采用净利润除以年初与期末总资产均值，均未年化。金融机构不计算毛利率、流动比率和净现比。缺项以
            — 表示。
          </p>
        </details>
      </article>
      <template v-if="detail">
        <article class="panel">
          <div class="top">
            <h3>财务报表</h3>
            <small>{{ period }} · {{ current.currency }} 元</small>
          </div>
          <div class="tabs">
            <button
              v-for="(text, k) in tabs"
              :key="k"
              :class="{ active: tab === k }"
              @click="tab = k"
            >
              {{ text }}
            </button>
          </div>
          <div v-if="Object.keys(selected).length">
            <div class="scroll">
              <table>
                <thead>
                  <tr>
                    <th>主要科目</th>
                    <th>本期金额</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="[key, title] in lineItems" :key="key">
                    <td>{{ title }}</td>
                    <td>{{ amount(selected[key]) }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
            <details :key="tab + period">
              <summary>查看全部原始字段（含同比及披露信息）</summary>
              <div class="scroll">
                <table>
                  <tbody>
                    <tr v-for="(v, k) in selected" :key="k">
                      <td>{{ k }}</td>
                      <td>{{ v }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </details>
            <p class="note">
              披露
              {{ String(selected.NOTICE_DATE || "—").slice(0, 10) }}　数据源更新
              {{ String(selected.UPDATE_DATE || "—").slice(0, 10) }}
            </p>
          </div>
          <el-empty v-else description="数据源未提供该期报表" />
        </article>
        <article class="panel">
          <div class="top">
            <h3>同行业对比</h3>
            <el-select
              v-model="peerMetric"
              @change="showAll = false"
              aria-label="排序指标"
              ><el-option
                v-for="k in metrics"
                :key="k"
                :label="measures[k][0] + ' ↓'"
                :value="k"
            /></el-select>
          </div>
          <p class="note">
            {{ data.segment }} · {{ name(period) }} · 同币种、同报表类型共
            {{ peers.length }} 家，按首个指标降序排列
          </p>
          <div class="scroll" v-if="peers.length > 1">
            <table class="peers">
              <thead>
                <tr>
                  <th>公司</th>
                  <th v-for="k in peerColumns" :key="k">
                    {{ measures[k][0] }}<br />{{ measures[k][1] }}
                  </th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="row in peers.filter(
                    (r, i) => showAll || i < 8 || r.code === code,
                  )"
                  :key="row.code"
                  :class="{ focus: row.code === code }"
                >
                  <td>
                    <RouterLink
                      :to="{ path: '/finance/' + row.code, query: { period } }"
                      >{{ row.name }} · {{ row.code }}</RouterLink
                    >
                  </td>
                  <td v-for="k in peerColumns" :key="k">{{ value(row, k) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else>暂无可比公司的同期数据。</p>
          <button v-if="peers.length > 8" @click="showAll = !showAll">
            {{ showAll ? "收起" : "展示全部同行" }}
          </button>
        </article>
        <p class="note">
          来源 · 东方财富 F10 合并财务报表　入库
          {{
            detail.synced.slice(0, 16).replace("T", " ")
          }}（北京时间）<br />展示当前收录的最新修订值，历史报告可能含后续更正。
        </p>
      </template>
    </template>
  </section>
</template>
<style scoped>
.finance {
  max-width: 1440px;
  margin: auto;
  font-variant-numeric: tabular-nums;
  min-width: 0;
}
.top,
.banner,
.page-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
}
.finance :deep(.el-autocomplete) {
  width: min(320px, 100%);
  max-width: 100%;
}
.finance :deep(.el-select) {
  width: 205px;
  max-width: 100%;
}
.banner {
  background: #123e36;
  border-top: 4px solid #c49d56;
  color: white;
  padding: 22px 28px;
  border-radius: 12px 12px 0 0;
}
.banner h2 {
  font-size: 27px;
  margin: 0 0 7px;
}
.banner small,
.banner p {
  font-size: 13px;
  color: #cbe2d9;
  font-weight: 400;
  margin: 8px 0 0;
}
.banner a {
  color: #eed39e;
  font-size: 14px;
}
.banner > div + div {
  text-align: right;
}
.highlights {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  background: white;
  border-radius: 0 0 12px 12px;
  overflow: hidden;
  border: 1px solid #dde7e1;
}
.finance button {
  background: none;
  cursor: pointer;
  border: 0;
  color: #17765a;
  padding: 7px 0;
}
.highlights button {
  display: grid;
  text-align: left;
  gap: 9px;
  font-size: 14px;
  padding: 19px 22px;
  border-bottom: 3px solid transparent;
  border-right: 1px solid #e4ede8;
  color: #466155;
}
.highlights button:disabled {
  cursor: default;
}
.highlights strong {
  color: #163b32;
  font-size: clamp(19px, 1.8vw, 27px);
  font-weight: 600;
}
.highlights small,
.highlights span,
.top small,
.note {
  font-weight: 400;
  color: #60756b;
  font-size: 13px;
  line-height: 1.7;
}
.highlights .active,
.tabs .active,
button:hover:not(:disabled) {
  background: #edf7f2;
  border-bottom-color: #17795d;
  color: #12654f;
}
.finance .panel {
  margin: 18px 0;
  padding: 22px 24px;
  min-width: 0;
}
.finance h3 {
  font-size: 18px;
  margin: 0;
}
.tabs {
  display: flex;
  gap: 12px;
  margin: 18px 0 12px;
}
.tabs button {
  padding: 9px;
  font-size: 14px;
  border-bottom: 2px solid transparent;
  color: #44594f;
}
.scroll {
  max-height: 480px;
  overflow: auto;
  max-width: 100%;
}
table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  font-size: 14px;
  text-align: right;
  white-space: nowrap;
}
td,
th {
  padding: 12px 14px;
  border-bottom: 1px solid #e3ebe6;
}
th {
  background: #f3f7f4;
  color: #536c60;
  font-weight: 500;
  position: sticky;
  top: 0;
}
td:first-child,
th:first-child {
  text-align: left;
}
tr.focus td {
  background: #e7f5ed;
  font-weight: 600;
}
tr:hover td {
  background: #f4faf5;
}
summary {
  color: #18795d;
  cursor: pointer;
  padding: 14px 0;
  font-size: 14px;
}
.notice {
  background: #fff5dd;
  padding: 12px;
}
@media (max-width: 1030px) {
  .highlights {
    grid-template-columns: 1fr 1fr;
  }
}
@media (max-width: 650px) {
  .banner > div + div {
    text-align: left;
  }
  .banner,
  .finance .panel {
    padding: 16px;
  }
  .highlights button {
    padding: 13px 10px;
  }
  .highlights strong {
    font-size: 17px;
  }
  .tabs {
    gap: 3px;
  }
  .tabs button {
    padding: 9px 5px;
    font-size: 13px;
  }
  td,
  th {
    padding: 10px;
    font-size: 13px;
  }
}
</style>

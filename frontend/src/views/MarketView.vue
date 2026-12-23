<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from "vue";
import { useRoute } from "vue-router";
import { api, errorText } from "../api";
import type { MarketStock, MarketSync } from "../types";
import { bars, change, format } from "../lib/market.mjs";
import MarketChart from "../components/MarketChart.vue";
type Quote = MarketStock & {
  last: ReturnType<typeof bars>[number] | undefined;
  percent: number | null;
  failure: string;
};
const entries = ref<Quote[]>([]),
  points = ref<ReturnType<typeof bars>>([]);
const selected = ref<Quote>(),
  search = ref(String(useRoute().query.code || "")),
  page = ref(1),
  total = ref(0);
const loading = ref(false),
  chartLoading = ref(false),
  error = ref(""),
  chartError = ref("");
const count = ref(60),
  mode = ref("日K"),
  sort = ref("default");
const sync = ref<MarketSync | null>(null);
const syncLabel = computed(() => {
  const item = sync.value;
  if (!item) return "等待首次同步";
  if (item.state === "RUNNING")
    return `同步中 ${item.processed} / ${item.total}`;
  if (item.state === "PARTIAL") return `${item.failures} 只待重试`;
  if (item.state !== "COMPLETED") return "同步中断，保留历史数据";
  return `数据截至 ${item.latestDay}`;
});
let listRequest = 0,
  chartRequest = 0,
  disposed = false;
const ordered = computed(() =>
  [...entries.value].sort((a, b) =>
    sort.value === "up"
      ? (b.percent ?? -Infinity) - (a.percent ?? -Infinity)
      : sort.value === "down"
        ? (a.percent ?? Infinity) - (b.percent ?? Infinity)
        : 0,
  ),
);
const latest = computed(() => points.value.at(-1));
const delta = computed(() =>
  change(latest.value?.close ?? null, points.value.at(-2)?.close ?? null),
);
const validCandles = computed(
  () =>
    points.value.length > 0 &&
    points.value.slice(-count.value).every((p) => p.open != null),
);
const rising = computed(
  () => entries.value.filter((p) => p.percent != null && p.percent > 0).length,
);
const falling = computed(
  () => entries.value.filter((p) => p.percent != null && p.percent < 0).length,
);
function tone(value: number | null | undefined) {
  return value == null || value === 0 ? "flat" : value > 0 ? "up" : "down";
}
async function select(entry: Quote) {
  selected.value = entry;
  points.value = [];
  chartError.value = "";
  chartLoading.value = true;
  const request = ++chartRequest;
  try {
    const result = await api.marketBars(entry.stockCode);
    if (request !== chartRequest || disposed) return;
    points.value = bars(result.items);
  } catch (e) {
    if (request === chartRequest) chartError.value = errorText(e);
  } finally {
    if (request === chartRequest) chartLoading.value = false;
  }
}
async function load() {
  const code = search.value.trim();
  const request = ++listRequest;
  ++chartRequest;
  chartLoading.value = false;
  points.value = [];
  loading.value = true;
  error.value = "";
  entries.value = [];
  const previous = selected.value?.stockCode;
  selected.value = undefined;
  try {
    const data = await api.marketStocks(code, page.value);
    if (request !== listRequest || disposed) return;
    sync.value = data.sync;
    const result = data.items.map((item) => {
      const rows = bars(item.recentQuotes ?? []);
      const last = rows.at(-1);
      return {
        ...item,
        last,
        percent: change(last?.close ?? null, rows.at(-2)?.close ?? null)
          .percent,
        failure: item.errorMessage ?? "",
      };
    });
    if (request !== listRequest || disposed) return;
    entries.value = result;
    total.value = data.total;
    const next = result.find((p) => p.stockCode === previous) ?? result[0];
    if (next) void select(next);
  } catch (e) {
    if (request === listRequest) error.value = errorText(e);
  } finally {
    if (request === listRequest) loading.value = false;
  }
}
function query() {
  page.value = 1;
  void load();
}
onMounted(load);
onUnmounted(() => {
  disposed = true;
  ++listRequest;
  ++chartRequest;
});
</script>
<template>
  <div class="market-page">
    <div class="page-heading">
      <div>
        <div class="eyebrow">MARKET DATA</div>
        <h1>行情中心</h1>
        <p>新浪财经 · 沪深北 A 股收盘日线 · {{ syncLabel }}</p>
      </div>
      <span class="small muted">北京时间 17:10 同步，20:10、22:10 补查</span>
    </div>
    <div class="market-summary">
      <div><span>行情范围</span><strong>沪深北 A 股</strong></div>
      <div>
        <span>{{ search.trim() ? "匹配股票" : "股票总数" }}</span
        ><strong>{{ total }}<small> 只</small></strong>
      </div>
      <div>
        <span>本页上涨 / 下跌</span
        ><strong
          ><b class="up">{{ rising }}</b
          ><small> / </small><b class="down">{{ falling }}</b></strong
        >
      </div>
      <div>
        <span>数据口径</span><strong>不复权<small> · 非实时</small></strong>
      </div>
    </div>
    <el-alert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      class="section-gap"
    />
    <div class="market-layout section-gap">
      <section
        class="panel market-list"
        v-loading="loading"
        aria-label="股票行情列表"
      >
        <div class="row-between">
          <h2>股票行情</h2>
          <el-button link type="primary" :loading="loading" @click="load"
            >刷新</el-button
          >
        </div>
        <el-input
          v-model="search"
          clearable
          placeholder="代码 / 名称 / 拼音或首字母"
          aria-label="股票代码、名称或拼音"
          maxlength="64"
          @keyup.enter="query"
          @clear="query"
          ><template #append
            ><el-button @click="query">查询</el-button></template
          ></el-input
        >
        <el-select v-model="sort" aria-label="行情排序" class="section-gap"
          ><el-option label="股票代码顺序" value="default" /><el-option
            label="本页涨幅优先"
            value="up" /><el-option label="本页跌幅优先" value="down"
        /></el-select>
        <div class="quote-table-head">
          <span>股票 / 行情日期</span><span>收盘价</span><span>涨跌幅</span>
        </div>
        <button
          v-for="entry in ordered"
          :key="entry.stockCode"
          class="quote-row"
          :class="{ active: selected?.stockCode === entry.stockCode }"
          @click="select(entry)"
          :aria-pressed="selected?.stockCode === entry.stockCode"
        >
          <span
            ><strong>{{ entry.stockName }}</strong
            ><small>{{ entry.exchange }} {{ entry.stockCode }}</small
            ><small>{{ entry.last?.date || "暂无有效行情" }}</small
            ><small v-if="entry.failure" class="quote-error"
              >同步异常，显示已存数据</small
            ></span
          ><b :class="tone(entry.percent)">{{ format(entry.last?.close) }}</b
          ><b :class="tone(entry.percent)"
            >{{ format(entry.percent, 2, true)
            }}{{ entry.percent == null ? "" : "%" }}</b
          >
        </button>
        <el-empty
          v-if="!loading && !entries.length"
          description="暂无匹配的股票"
          :image-size="65"
        />
        <el-pagination
          v-model:current-page="page"
          :total="total"
          :page-size="10"
          :pager-count="5"
          size="small"
          layout="prev, pager, next"
          class="section-gap"
          @current-change="load"
        />
        <p class="small muted">
          涨跌幅按相邻两个已保存交易日的收盘价计算；停牌等情况可能导致各股最近交易日不同。
        </p>
      </section>
      <section
        class="panel market-detail"
        v-loading="chartLoading"
        aria-label="个股行情详情"
      >
        <template v-if="selected">
          <el-alert
            v-if="latest && sync?.latestDay && latest.date < sync.latestDay"
            type="warning"
            :closable="false"
            :title="`该股最近交易日为 ${latest.date}，尚无 ${sync.latestDay} 日线`"
          />
          <div class="row-between">
            <div>
              <div class="eyebrow">个股行情</div>
              <h2>
                {{ selected.stockName }} · {{ selected.exchange }}
                {{ selected.stockCode }}
                <el-tag type="info" size="small">历史日线</el-tag>
                <RouterLink
                  :to="'/company/' + selected.stockCode"
                  style="font-size: 14px"
                  >公司研究 ↗</RouterLink
                >
              </h2>
            </div>
            <span class="small muted">行情日期 {{ latest?.date || "—" }}</span>
          </div>
          <el-alert
            v-if="chartError"
            :title="chartError"
            type="error"
            :closable="false"
            ><el-button link @click="select(selected)"
              >重新加载</el-button
            ></el-alert
          >
          <template v-else-if="latest">
            <div class="quote-hero">
              <div :class="tone(delta.percent)">
                <span class="small">最新保存收盘价</span
                ><strong>{{ format(latest.close) }}</strong
                ><span
                  >{{ format(delta.amount, 2, true) }} /
                  {{ format(delta.percent, 2, true)
                  }}{{ delta.percent == null ? "" : "%" }}</span
                >
              </div>
              <dl>
                <div>
                  <dt>开盘</dt>
                  <dd>{{ format(latest.open) }}</dd>
                </div>
                <div>
                  <dt>最高</dt>
                  <dd>{{ format(latest.high) }}</dd>
                </div>
                <div>
                  <dt>最低</dt>
                  <dd>{{ format(latest.low) }}</dd>
                </div>
                <div>
                  <dt>前一收盘</dt>
                  <dd>{{ format(points.at(-2)?.close) }}</dd>
                </div>
                <div>
                  <dt>成交量（股）</dt>
                  <dd>{{ format(latest.volume, 0) }}</dd>
                </div>
                <div>
                  <dt>入库时间（北京时间）</dt>
                  <dd>
                    {{
                      selected.updatedAt
                        ? new Date(selected.updatedAt).toLocaleString("zh-CN", {
                            timeZone: "Asia/Shanghai",
                            hour12: false,
                          })
                        : "—"
                    }}
                  </dd>
                </div>
              </dl>
            </div>
            <div class="chart-toolbar">
              <el-radio-group v-model="mode" size="small"
                ><el-radio-button value="日K">日K</el-radio-button
                ><el-radio-button value="收盘走势"
                  >收盘走势</el-radio-button
                ></el-radio-group
              ><el-radio-group v-model="count" size="small"
                ><el-radio-button :value="20">近20条</el-radio-button
                ><el-radio-button :value="60">近60条</el-radio-button
                ><el-radio-button :value="100">近100条</el-radio-button
                ><el-radio-button :value="250"
                  >近250条</el-radio-button
                ></el-radio-group
              >
            </div>
            <p v-if="mode === '日K' && !validCandles" class="small muted">
              部分记录缺少有效开高低价格，当前展示收盘走势。
            </p>
            <MarketChart :points="points" :count="count" :mode="mode" />
            <p class="small muted">
              展示最近 {{ Math.min(count, points.length) }} 条有效记录 ·
              均线按已加载记录计算 · 不复权，除权除息日可能出现价格跳空 ·
              滚轮缩放，拖动底部滑块查看区间。
            </p>
            <details class="market-records">
              <summary>查看最近交易记录</summary>
              <el-table
                :data="[...points].reverse().slice(0, 10)"
                size="small"
                max-height="330"
                ><el-table-column
                  prop="date"
                  label="日期"
                  min-width="110"
                /><el-table-column
                  v-for="[field, label] in [
                    ['open', '开盘'],
                    ['high', '最高'],
                    ['low', '最低'],
                    ['close', '收盘'],
                    ['volume', '成交量'],
                  ]"
                  :key="field"
                  :label="label"
                  min-width="95"
                  ><template #default="{ row }">{{
                    format(row[field], field === "volume" ? 0 : 2)
                  }}</template></el-table-column
                ></el-table
              >
            </details>
          </template>
          <el-empty
            v-else-if="!chartLoading"
            description="暂无有效价格记录，请到数据管理检查或更新资料"
          />
        </template>
        <el-empty v-else description="选择左侧股票查看行情" />
      </section>
    </div>
  </div>
</template>
<style scoped>
.market-page {
  --quote-up: #c9343e;
  --quote-down: #168064;
  color: #293d38;
}
.up {
  color: var(--quote-up);
}
.down {
  color: var(--quote-down);
}
.flat {
  color: #697975;
}
.market-summary {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  background: #fff;
  border: 1px solid #e2e8df;
  border-top: 3px solid #19785e;
  border-radius: 8px;
  padding: 20px 0;
}
.market-summary > div {
  padding: 0 22px;
  border-right: 1px solid #e8ece9;
}
.market-summary > div:last-child {
  border: 0;
}
.market-summary span {
  display: block;
  font-size: 11px;
  color: #7b897e;
  margin-bottom: 10px;
}
.market-summary strong {
  font-size: 20px;
  font-weight: 600;
}
.market-summary small {
  font-size: 12px;
  font-weight: 400;
}
.market-layout {
  display: grid;
  grid-template-columns: 310px minmax(0, 1fr);
  gap: 18px;
  align-items: start;
}
.market-list {
  padding: 18px 14px;
}
.market-detail {
  min-width: 0;
  padding: 22px;
}
.quote-table-head,
.quote-row {
  display: grid;
  grid-template-columns: 1.25fr 1fr 1fr;
  gap: 5px;
  align-items: center;
  text-align: right;
}
.quote-table-head {
  font-size: 10px;
  color: #7b897e;
  margin-top: 18px;
  padding: 12px 8px;
  border-bottom: 1px solid #edf0ee;
}
.quote-table-head > :first-child,
.quote-row > :first-child {
  text-align: left;
}
.quote-row {
  width: 100%;
  padding: 15px 8px;
  border: 0;
  border-bottom: 1px solid #edf0ee;
  background: white;
  color: inherit;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}
.quote-row strong {
  font-size: 15px;
  letter-spacing: 0.5px;
}
.quote-row small {
  display: block;
  color: #87918c;
  font-size: 10px;
  margin-top: 5px;
}
.quote-row:hover {
  background: #f5f8f6;
}
.quote-row.active {
  background: #eaf3ee;
  box-shadow: inset 3px 0 #19785e;
}
.quote-row:focus-visible {
  outline: 2px solid #19785e;
  outline-offset: -2px;
}
.quote-row .quote-error {
  color: #b54a3b;
}
.quote-hero {
  display: grid;
  grid-template-columns: 170px minmax(0, 1fr);
  gap: 22px;
  border-top: 1px solid #edf0ee;
  border-bottom: 1px solid #edf0ee;
  padding: 22px 0;
  margin: 10px 0 22px;
}
.quote-hero > div {
  display: flex;
  flex-direction: column;
  gap: 9px;
  font-variant-numeric: tabular-nums;
}
.quote-hero strong {
  font-size: 38px;
  font-weight: 650;
  letter-spacing: -1px;
}
.quote-hero dl {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 18px 12px;
  margin: 0;
}
.quote-hero dt {
  font-size: 10px;
  color: #849189;
}
.quote-hero dd {
  margin: 7px 0 0;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.chart-toolbar {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 12px;
}
.market-records {
  border-top: 1px solid #e8ece9;
  padding-top: 14px;
}
.market-records summary {
  cursor: pointer;
  font-size: 12px;
  color: #597568;
  margin-bottom: 14px;
}
@media (max-width: 1250px) {
  .market-layout {
    grid-template-columns: 260px minmax(0, 1fr);
  }
  .quote-hero {
    grid-template-columns: 1fr;
  }
  .market-summary strong {
    font-size: 17px;
  }
}
@media (max-width: 900px) {
  .market-layout {
    grid-template-columns: 1fr;
  }
  .market-summary {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 22px 0;
  }
  .market-summary > div:nth-child(2) {
    border: 0;
  }
}
@media (max-width: 760px) {
  .market-detail {
    padding: 15px;
  }
  .quote-hero dl {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .market-summary > div {
    padding: 0 14px;
  }
  .page-heading {
    flex-wrap: wrap;
  }
}
</style>

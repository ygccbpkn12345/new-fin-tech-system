<script setup lang="ts">
import { ref, reactive, onMounted, onUnmounted, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { ElMessage } from "element-plus";
import { api, key, errorText } from "../api";
import type { Stock, Task, Report, Reflection } from "../types";
import PriceChart from "../components/PriceChart.vue";
const route = useRoute(),
  router = useRouter();
const stocks = ref<Pick<Stock, "stockCode" | "stockName" | "available">[]>([]),
  dates = ref<string[]>([]),
  task = ref<Task>(),
  report = ref<Report>(),
  reflection = ref<Reflection>(),
  busy = ref(false),
  error = ref("");
const form = reactive({
  stockCode: "",
  analysisDate: "",
  dataSource: "mysql",
});
const names: Record<string, string> = {
  market_analyst: "市场分析",
  news_analyst: "新闻分析",
  fundamentals_analyst: "基本面",
  industry_analyst: "行业分析",
  momentum_analyst: "动量联动",
  router: "动态权重",
  manager: "综合决策",
  risk_manager: "风险审查",
  final_decision: "最终结论",
};
const actionNames: Record<string, string> = {
  BUY: "买入倾向",
  CAUTIOUS_BUY: "谨慎买入倾向",
  HOLD: "观望",
  UNKNOWN: "未明确",
};
const terminal = new Set([
  "COMPLETED",
  "FAILED",
  "INTERRUPTED",
  "NOT_APPLICABLE",
  "UNKNOWN",
]);
let timer: ReturnType<typeof setTimeout> | undefined,
  source: EventSource | undefined,
  disposed = false,
  refreshing = false;
let requestKey = key();
watch(
  () => [form.stockCode, form.analysisDate, form.dataSource],
  () => {
    requestKey = key();
  },
);
let searchId = 0,
  dateId = 0;
async function searchStocks(keyword = "") {
  const id = ++searchId;
  try {
    const items =
      form.dataSource === "mysql"
        ? (await api.marketStocks(keyword, 1)).items.map((s) => ({
            ...s,
            available: s.recentQuotes.length > 0,
          }))
        : (await api.stocks({ size: 100 })).items;
    if (id === searchId) stocks.value = items;
  } catch (e) {
    if (id === searchId) error.value = errorText(e);
  }
}
async function changeSource() {
  ++dateId;
  dates.value = [];
  stocks.value = [];
  form.stockCode = "";
  form.analysisDate = "";
  await searchStocks();
  form.stockCode =
    stocks.value.find((s) => s.available)?.stockCode ||
    stocks.value[0]?.stockCode ||
    "";
  if (form.stockCode) await stockChanged();
}
async function stockChanged() {
  const id = ++dateId;
  form.analysisDate = "";
  dates.value = [];
  try {
    const choices =
      form.dataSource === "mysql"
        ? (await api.marketBars(form.stockCode)).items
            .map((b) => String(b.date))
            .sort()
        : (await api.dates(form.stockCode)).dates;
    if (id !== dateId) return;
    dates.value = choices;
    form.analysisDate = dates.value.at(-1) || "";
    error.value = "";
  } catch (e) {
    if (id !== dateId) return;
    dates.value = [];
    form.analysisDate = "";
    error.value = errorText(e);
  }
}
function close() {
  if (timer) clearTimeout(timer);
  source?.close();
  source = undefined;
}
async function refresh() {
  if (!task.value || refreshing || disposed) return;
  refreshing = true;
  try {
    task.value = await api.task(task.value.analysisId);
    error.value = "";
    if (task.value.resultAvailable && !report.value)
      report.value = await api.report(task.value.analysisId);
    if (task.value.resultAvailable)
      reflection.value = await api.reflection(task.value.analysisId);
    if (terminal.has(task.value.status)) source?.close();
  } catch (e) {
    error.value = errorText(e);
  } finally {
    refreshing = false;
    if (
      !disposed &&
      task.value &&
      (!terminal.has(task.value.status) ||
        !terminal.has(task.value.reflectionStatus))
    ) {
      if (timer) clearTimeout(timer);
      timer = setTimeout(refresh, 2000);
    }
  }
}
function subscribe(id: string) {
  source?.close();
  source = new EventSource(`/api/v1/analyses/${id}/events`);
  for (const name of ["module_completed", "completed", "failed", "interrupted"])
    source.addEventListener(name, () => refresh());
}
async function load(id: string) {
  close();
  report.value = undefined;
  reflection.value = undefined;
  try {
    const saved = await api.task(id);
    task.value = saved;
    form.dataSource = saved.dataSource;
    form.stockCode = saved.stockCode;
    await searchStocks(saved.stockCode);
    await stockChanged();
    form.analysisDate = dates.value.includes(saved.analysisDate)
      ? saved.analysisDate
      : "";
    await refresh();
    if (!terminal.has(task.value.status)) subscribe(id);
  } catch (e) {
    error.value = errorText(e);
  }
}
async function start(fresh = false) {
  if (!form.stockCode || !form.analysisDate) {
    ElMessage.warning("请选择已有资料的股票和有效日期");
    return;
  }
  busy.value = true;
  error.value = "";
  if (fresh) requestKey = key();
  try {
    const n = await api.start({ ...form }, requestKey);
    task.value = n;
    report.value = undefined;
    reflection.value = undefined;
    await router.replace({ path: "/analysis", query: { id: n.analysisId } });
    await load(n.analysisId);
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
onMounted(async () => {
  if (typeof route.query.id === "string") await load(route.query.id);
  else {
    try {
      form.dataSource = (await api.settings()).dataConfig.dataSource;
    } catch (e) {
      error.value = errorText(e);
    }
    await changeSource();
  }
});
watch(
  () => route.query.id,
  (id) => {
    if (typeof id === "string" && id !== task.value?.analysisId) load(id);
  },
);
onUnmounted(() => {
  disposed = true;
  close();
});
function percent(v: number | null | undefined) {
  return v == null ? "未提供" : `${Math.round(v * 100)}%`;
}
</script>
<template>
  <section>
    <div class="page-heading">
      <div>
        <div class="eyebrow">RESEARCH / 01</div>
        <h1>分析工作台</h1>
        <p>
          MySQL 提供不复权日线。新闻、财报和行业资料来自本地文件，缺失时会标注。
        </p>
      </div>
      <RouterLink to="/history" class="text-link">查看分析历史 ↗</RouterLink>
    </div>
    <div class="panel control-panel">
      <el-form inline label-position="top"
        ><el-form-item label="研究股票"
          ><el-select
            v-model="form.stockCode"
            filterable
            :remote="form.dataSource === 'mysql'"
            :remote-method="searchStocks"
            placeholder="代码、名称、拼音"
            @change="stockChanged"
            style="width: 220px"
            ><el-option
              v-for="s in stocks"
              :key="s.stockCode"
              :value="s.stockCode"
              :label="`${s.stockCode} · ${s.stockName}${s.available ? '' : '（资料不全）'}`" /></el-select></el-form-item
        ><el-form-item label="分析日期"
          ><el-select
            v-model="form.analysisDate"
            filterable
            placeholder="选择可用交易日"
            style="width: 175px"
            ><el-option
              v-for="d in dates"
              :key="d"
              :value="d"
              :label="d" /></el-select></el-form-item
        ><el-form-item label="数据源"
          ><el-select
            v-model="form.dataSource"
            @change="changeSource"
            style="width: 155px"
            ><el-option label="MySQL 日线" value="mysql" /><el-option
              label="本地资料"
              value="local_file" /><el-option
              label="BaoStock"
              value="baostock" /><el-option
              label="Tushare"
              value="tushare" /></el-select></el-form-item
        ><el-form-item label=" "
          ><el-button
            type="primary"
            :loading="busy"
            :disabled="!!task && !terminal.has(task.status)"
            @click="start(!!task && terminal.has(task.status))"
            >{{
              task && terminal.has(task.status) ? "重新分析" : "开始分析"
            }}</el-button
          ></el-form-item
        ></el-form
      >
      <div class="muted small">
        日期由已有资料决定。需要准备新资料时，前往
        <RouterLink to="/data">数据准备</RouterLink>。
      </div>
    </div>
    <el-alert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      class="section-gap"
    />
    <div v-if="!task" class="panel empty-state">
      <span class="empty-symbol">↗</span>
      <h2>准备开始一项研究</h2>
      <p>市场、新闻、基本面、行业与动量五个角度，形成一份可回看的报告。</p>
      <div class="empty-tags">
        <span>五类分析</span><span>过程可见</span><span>历史保存</span>
      </div>
    </div>
    <template v-else
      ><div class="panel section-gap">
        <div class="row-between">
          <div>
            <span class="eyebrow">ANALYSIS PROCESS</span>
            <h2>
              {{ task.stockName }}
              <span class="muted">{{ task.stockCode }}</span>
            </h2>
          </div>
          <div class="tag-row">
            <el-tag
              :type="
                task.analysisMode === 'mock'
                  ? 'warning'
                  : task.analysisMode === 'model'
                    ? 'success'
                    : 'info'
              "
              >{{
                task.analysisMode === "mock"
                  ? "演示分析"
                  : task.analysisMode === "model"
                    ? "真实模型"
                    : "模式待确认"
              }}</el-tag
            ><el-tag>{{ task.status }}</el-tag
            ><span class="muted small"
              >{{ task.analysisDate
              }}{{
                task.dataSource === "mysql" ? " · MySQL 不复权日线" : ""
              }}</span
            >
          </div>
        </div>
        <el-progress
          v-if="task.progress !== null"
          :percentage="task.progress"
          :status="task.status === 'FAILED' ? 'exception' : undefined"
        />
        <div class="module-grid">
          <div
            v-for="m in task.modules"
            :key="m.module"
            class="module-chip"
            :class="{ done: m.status === 'COMPLETED' }"
          >
            <span>{{ m.status === "COMPLETED" ? "✓" : "○" }}</span
            >{{ names[m.module] || m.module }}
          </div>
        </div>
        <p v-if="task.analysisMode === 'mock'" class="muted small">
          演示模式不提供真实模块执行快照；灰色节点不代表后台仍在运行。
        </p>
        <el-alert
          v-if="task.errorMessage"
          :title="task.errorMessage"
          type="warning"
          :closable="false"
        />
      </div>
      <template v-if="report"
        ><div class="metric-grid section-gap">
          <div class="panel metric">
            <span>最终倾向</span
            ><strong>{{ actionNames[report.finalDecision.action] }}</strong
            ><small>报告建议</small>
          </div>
          <div class="panel metric">
            <span>建议投入现金比例</span
            ><strong>{{ percent(report.finalDecision.positionRatio) }}</strong
            ><small>当前可用现金口径</small>
          </div>
          <div class="panel metric">
            <span>模型自报置信度</span
            ><strong>{{ percent(report.finalDecision.confidence) }}</strong
            ><small>不是预测成功概率</small>
          </div>
          <div class="panel metric">
            <span>后台反思</span
            ><strong class="status-word">{{
              reflection?.status || task.reflectionStatus
            }}</strong
            ><small>与主分析独立执行</small>
          </div>
        </div>
        <div class="panel section-gap">
          <div class="row-between">
            <h2>历史价格</h2>
            <span class="muted small"
              >截至 {{ report.analysisDate }} ·
              {{
                report.analysisMode === "mock" ? "演示数据" : "报告数据"
              }}</span
            >
          </div>
          <PriceChart
            v-if="report.chartData.length"
            :points="report.chartData"
          /><el-empty
            v-else
            description="报告未提供价格曲线"
            :image-size="65"
          />
        </div>
        <div class="section-title">
          <h2>分析师报告</h2>
          <span class="muted">独立视角与信号</span>
        </div>
        <div class="analyst-grid">
          <article
            v-for="a in report.analysts"
            :key="a.module"
            class="panel analyst-card"
          >
            <div class="row-between">
              <h3>{{ a.name }}</h3>
              <el-tag
                size="small"
                :type="a.signal === 'BULLISH' ? 'success' : 'info'"
                >{{ a.signal }}</el-tag
              >
            </div>
            <div class="small muted">
              自报置信度 {{ percent(a.confidence) }} · 路由权重
              {{ percent(a.routeWeight) }}
            </div>
            <p class="report-text">{{ a.report || "未提供报告" }}</p>
          </article>
        </div>
        <div class="two-columns section-gap">
          <article class="panel">
            <div class="eyebrow">DECISION</div>
            <h2>综合决策</h2>
            <p class="report-text">
              {{
                report.finalDecision.rawText ||
                report.finalDecision.coreReason ||
                "未提供完整决策文本"
              }}
            </p>
          </article>
          <article class="panel">
            <div class="eyebrow">RISK REVIEW</div>
            <h2>风险审查</h2>
            <p class="report-text">
              {{
                report.riskAssessment.rawText ||
                report.riskAssessment.summary ||
                "未提供风险文本"
              }}
            </p>
          </article>
        </div>
        <div class="panel section-gap">
          <div class="row-between">
            <h2>反思与复盘</h2>
            <el-tag type="info">{{ reflection?.status || "PENDING" }}</el-tag>
          </div>
          <p v-if="reflection?.content?.fullText" class="report-text">
            {{ reflection.content.fullText }}
          </p>
          <p v-else class="muted">
            {{
              reflection?.reason ||
              reflection?.errorMessage ||
              (reflection?.status === "COMPLETED"
                ? "本次没有可展示的反思文本。"
                : "后台反思尚未完成，主报告已可阅读。")
            }}
          </p>
          <el-alert
            v-if="reflection?.environmentSimulation"
            title="以下为原有当天涨跌模拟，不是对未来收益的回测。"
            type="info"
            :closable="false"
          />
          <p v-if="reflection?.environmentSimulation" class="report-text">
            {{ reflection.environmentSimulation.outcomeDescription }}
          </p>
        </div>
        <div class="report-notes">
          <p v-for="w in report.warnings" :key="w">{{ w }}</p>
        </div></template
      ></template
    >
  </section>
</template>

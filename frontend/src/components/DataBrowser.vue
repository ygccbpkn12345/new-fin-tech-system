<script setup lang="ts">
import { onMounted, onUnmounted, reactive, ref, watch } from "vue";
import { api, errorText } from "../api";
import type { Dataset, DataRows, FetchJob } from "../types";

const PAGE_SIZE = 10;
const props = defineProps<{ revision: number }>();
const tab = ref("datasets"),
  error = ref("");
const filters = reactive({ stockCode: "", dataType: "", status: "" });
const datasets = ref<Dataset[]>([]),
  jobs = ref<FetchJob[]>([]);
const dataTotal = ref(0),
  jobTotal = ref(0),
  dataPage = ref(1),
  jobPage = ref(1);
const loading = ref(false),
  jobsLoading = ref(false);
const selected = ref<Dataset>(),
  detail = ref<FetchJob>();
const previewOpen = ref(false),
  detailOpen = ref(false),
  rowsLoading = ref(false);
const rows = ref<DataRows>(),
  rowPage = ref(1),
  dateRange = ref<string[]>([]);
const previewError = ref("");
const types = [
  ["technical_indicators", "技术行情"],
  ["news", "新闻"],
  ["fundamentals_balance", "资产负债表"],
  ["fundamentals_income", "利润表"],
  ["fundamentals_cashflow", "现金流量表"],
  ["result", "涨跌幅"],
];
const states: Record<string, string> = {
  SUBMITTING: "提交中",
  RUNNING: "抓取中",
  SUCCEEDED: "已完成",
  PARTIAL: "部分完成",
  FAILED: "失败",
  UNKNOWN: "待核查",
};
const moduleNames: Record<string, string> = {
  market: "行情",
  news: "新闻",
  balanceSheet: "资产负债表",
  incomeStatement: "利润表",
  cashFlowStatement: "现金流量表",
};
let dataRequest = 0,
  jobRequest = 0,
  rowRequest = 0,
  disposed = false;
let timer: ReturnType<typeof setTimeout> | undefined;
function time(value: string) {
  return value
    ? new Date(value).toLocaleString("zh-CN", {
        timeZone: "Asia/Shanghai",
        hour12: false,
      })
    : "—";
}
function tone(state: string) {
  if (state === "SUCCEEDED") return "success";
  if (state === "FAILED") return "danger";
  if (["PARTIAL", "UNKNOWN"].includes(state)) return "warning";
  return "info";
}
async function loadData() {
  const request = ++dataRequest;
  loading.value = true;
  try {
    const result = await api.datasets({
      stockCode: filters.stockCode.trim(),
      dataType: filters.dataType,
      page: dataPage.value,
      size: PAGE_SIZE,
    });
    if (request !== dataRequest || disposed) return;
    datasets.value = result.items;
    dataTotal.value = result.total;
  } catch (e) {
    if (request === dataRequest) error.value = errorText(e);
  } finally {
    if (request === dataRequest) loading.value = false;
  }
}
async function loadJobs() {
  const request = ++jobRequest;
  if (timer) clearTimeout(timer);
  jobsLoading.value = true;
  try {
    const result = await api.fetchJobs({
      stockCode: filters.stockCode.trim(),
      status: filters.status,
      page: jobPage.value,
      size: PAGE_SIZE,
    });
    if (request !== jobRequest || disposed) return;
    const completed = jobs.value.some(
      (old) =>
        ["RUNNING", "SUBMITTING"].includes(old.status) &&
        result.items.some(
          (next) =>
            next.jobId === old.jobId &&
            !["RUNNING", "SUBMITTING"].includes(next.status),
        ),
    );
    jobs.value = result.items;
    jobTotal.value = result.total;
    if (detail.value)
      detail.value =
        result.items.find((j) => j.jobId === detail.value?.jobId) ||
        detail.value;
    if (completed) await loadData();
    if (result.items.some((j) => ["RUNNING", "SUBMITTING"].includes(j.status)))
      timer = setTimeout(loadJobs, 2500);
  } catch (e) {
    if (request === jobRequest) error.value = errorText(e);
  } finally {
    if (request === jobRequest) jobsLoading.value = false;
  }
}
async function refresh() {
  error.value = "";
  await Promise.all([loadData(), loadJobs()]);
}
async function search() {
  dataPage.value = 1;
  jobPage.value = 1;
  await refresh();
}
async function loadRows() {
  if (!selected.value) return;
  const request = ++rowRequest;
  // Preserve the total while loading so pagination does not reset to page 1.
  rowsLoading.value = true;
  previewError.value = "";
  try {
    const result = await api.dataRows(
      selected.value.stockCode,
      selected.value.dataType,
      {
        page: rowPage.value,
        size: PAGE_SIZE,
        dateFrom: dateRange.value?.[0],
        dateTo: dateRange.value?.[1],
      },
    );
    if (request === rowRequest && !disposed) rows.value = result;
  } catch (e) {
    if (request === rowRequest) previewError.value = errorText(e);
  } finally {
    if (request === rowRequest) rowsLoading.value = false;
  }
}
function preview(item: Dataset) {
  selected.value = item;
  rowPage.value = 1;
  dateRange.value = [];
  rows.value = undefined;
  previewOpen.value = true;
  loadRows();
}
function filterRows() {
  rowPage.value = 1;
  loadRows();
}
function showData(job: FetchJob) {
  filters.stockCode = job.stockCode;
  filters.dataType = "";
  tab.value = "datasets";
  detailOpen.value = false;
  search();
}
watch(() => props.revision, refresh);
onMounted(refresh);
onUnmounted(() => {
  disposed = true;
  if (timer) clearTimeout(timer);
});
</script>

<template>
  <section class="panel section-gap" style="margin-bottom: 24px">
    <div class="row-between">
      <div>
        <div class="eyebrow">DATA CATALOG</div>
        <h2>数据目录与抓取记录</h2>
      </div>
      <el-button :loading="loading || jobsLoading" @click="refresh"
        >刷新数据</el-button
      >
    </div>
    <el-alert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      class="section-gap"
    />
    <el-tabs v-model="tab">
      <el-tab-pane label="历史与当前数据" name="datasets" />
      <el-tab-pane label="抓取记录" name="jobs" />
    </el-tabs>
    <div class="filter-row">
      <el-input
        v-model="filters.stockCode"
        clearable
        maxlength="6"
        placeholder="股票代码，留空查看全部"
        style="width: 240px"
        @keyup.enter="search"
        @clear="search"
      />
      <el-select
        v-if="tab === 'datasets'"
        v-model="filters.dataType"
        clearable
        placeholder="全部数据类型"
        style="width: 200px"
        @change="search"
      >
        <el-option
          v-for="[value, label] in types"
          :key="value"
          :value="value"
          :label="label"
        />
      </el-select>
      <el-select
        v-else
        v-model="filters.status"
        clearable
        placeholder="全部抓取状态"
        style="width: 200px"
        @change="search"
      >
        <el-option
          v-for="(label, value) in states"
          :key="value"
          :value="value"
          :label="label"
        />
      </el-select>
      <el-button type="primary" @click="search">查询</el-button>
    </div>
    <template v-if="tab === 'datasets'">
      <p class="small muted">
        包含已有历史资料、上传资料和新抓取后保存的数据，按文件更新时间排列。时间显示为北京时间。
      </p>
      <el-table
        v-loading="loading"
        :data="datasets"
        stripe
        empty-text="暂无数据，请在下方抓取或上传资料"
      >
        <el-table-column prop="stockCode" label="股票代码" width="105" />
        <el-table-column prop="label" label="数据类型" min-width="130" />
        <el-table-column label="记录数" width="100"
          ><template #default="{ row }">{{
            row.rowCount ?? "—"
          }}</template></el-table-column
        >
        <el-table-column label="数据日期范围" min-width="220"
          ><template #default="{ row }"
            >{{ row.dateFrom || "—" }} ~ {{ row.dateTo || "—" }}</template
          ></el-table-column
        >
        <el-table-column label="更新时间" min-width="180"
          ><template #default="{ row }">{{
            time(row.updatedAt)
          }}</template></el-table-column
        >
        <el-table-column label="操作" width="110" fixed="right"
          ><template #default="{ row }"
            ><el-button link type="primary" @click="preview(row)"
              >查看数据</el-button
            ></template
          ></el-table-column
        >
      </el-table>
      <p
        v-for="item in datasets.filter((d) => d.errorMessage)"
        :key="item.stockCode + item.dataType"
        class="small"
      >
        {{ item.stockCode }} / {{ item.label }}：{{ item.errorMessage }}
      </p>
      <el-pagination
        v-model:current-page="dataPage"
        :page-size="PAGE_SIZE"
        :total="dataTotal"
        layout="total, prev, pager, next"
        class="section-gap"
        @current-change="loadData"
      />
    </template>
    <template v-else>
      <p class="small muted">
        记录由本平台提交的抓取任务，刷新或重开页面后仍可查询。部分完成和失败任务可查看各资料的处理结果。
      </p>
      <el-table
        v-loading="jobsLoading"
        :data="jobs"
        stripe
        empty-text="暂无抓取记录"
      >
        <el-table-column prop="stockCode" label="股票代码" width="100" />
        <el-table-column prop="dataSource" label="数据源" width="110" />
        <el-table-column label="请求日期" min-width="220"
          ><template #default="{ row }"
            >{{ row.startDate }} ~ {{ row.endDate }}</template
          ></el-table-column
        >
        <el-table-column label="状态" width="110"
          ><template #default="{ row }"
            ><el-tag :type="tone(row.status)">{{
              states[row.status] || row.status
            }}</el-tag></template
          ></el-table-column
        >
        <el-table-column label="行情行数" width="100"
          ><template #default="{ row }">{{
            row.result?.marketRowCount ?? "—"
          }}</template></el-table-column
        >
        <el-table-column label="提交时间" min-width="180"
          ><template #default="{ row }">{{
            time(row.createdAt)
          }}</template></el-table-column
        >
        <el-table-column label="操作" width="170" fixed="right"
          ><template #default="{ row }">
            <el-button
              link
              type="primary"
              @click="
                detail = row;
                detailOpen = true;
              "
              >详情</el-button
            >
            <el-button link type="primary" @click="showData(row)"
              >查看数据</el-button
            >
          </template></el-table-column
        >
      </el-table>
      <el-pagination
        v-model:current-page="jobPage"
        :page-size="PAGE_SIZE"
        :total="jobTotal"
        layout="total, prev, pager, next"
        class="section-gap"
        @current-change="loadJobs"
      />
    </template>
    <p class="small muted">
      目录展示当前保存的文件内容；同类资料再次抓取或上传会替换原文件。抓取记录保留任务结果，查看数据打开的是该股票当前资料。
    </p>
  </section>

  <el-dialog
    v-model="previewOpen"
    :title="`${selected?.stockCode} · ${selected?.label}`"
    width="90%"
    top="5vh"
  >
    <div class="filter-row">
      <el-date-picker
        v-model="dateRange"
        type="daterange"
        value-format="YYYY-MM-DD"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
        @change="filterRows"
      />
      <el-button :loading="rowsLoading" @click="loadRows">刷新</el-button>
    </div>
    <el-alert
      v-if="previewError"
      :title="previewError"
      type="error"
      :closable="false"
      class="section-gap"
    />
    <div v-loading="rowsLoading">
      <el-table
        :data="rows?.items || []"
        stripe
        border
        max-height="520"
        empty-text="所选范围暂无数据"
      >
        <el-table-column
          v-for="column in rows?.columns || []"
          :key="column"
          :label="column"
          min-width="170"
          show-overflow-tooltip
        >
          <template #default="{ row }">{{ row[column] || "—" }}</template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-model:current-page="rowPage"
        :page-size="PAGE_SIZE"
        :total="rows?.total || 0"
        layout="total, prev, pager, next"
        class="section-gap"
        @current-change="loadRows"
      />
    </div>
    <p class="small muted">
      按资料日期从新到旧展示；表头保留原文件字段。长文本可将鼠标移到单元格查看。
    </p>
  </el-dialog>
  <el-dialog v-model="detailOpen" title="抓取任务详情" width="min(720px, 92%)">
    <template v-if="detail">
      <el-descriptions :column="1" border>
        <el-descriptions-item label="任务编号">{{
          detail.jobId
        }}</el-descriptions-item>
        <el-descriptions-item label="股票 / 数据源"
          >{{ detail.stockCode }} /
          {{ detail.dataSource }}</el-descriptions-item
        >
        <el-descriptions-item label="请求日期"
          >{{ detail.startDate }} ~ {{ detail.endDate }}</el-descriptions-item
        >
        <el-descriptions-item label="状态">{{
          states[detail.status] || detail.status
        }}</el-descriptions-item>
        <el-descriptions-item label="结果">{{
          detail.errorMessage || detail.result?.message || "抓取任务处理中…"
        }}</el-descriptions-item>
        <el-descriptions-item label="更新时间">{{
          time(detail.updatedAt)
        }}</el-descriptions-item>
      </el-descriptions>
      <el-table
        :data="
          Object.entries(detail.result?.modules || {}).map(
            ([name, result]) => ({
              name: moduleNames[name] || name,
              ...result,
            }),
          )
        "
        class="section-gap"
        empty-text="暂无分项结果"
      >
        <el-table-column prop="name" label="资料" />
        <el-table-column label="状态"
          ><template #default="{ row }">{{
            row.status === "OK" ? "成功" : "失败"
          }}</template></el-table-column
        >
        <el-table-column prop="count" label="记录数" />
        <el-table-column prop="message" label="说明" min-width="220" />
      </el-table>
      <p v-if="detail.status === 'UNKNOWN'" class="small muted">
        任务结果待核查，请先检查数据目录；该状态不会自动重新抓取。
      </p>
      <el-button type="primary" @click="showData(detail)"
        >查看该股票当前数据</el-button
      >
    </template>
  </el-dialog>
</template>

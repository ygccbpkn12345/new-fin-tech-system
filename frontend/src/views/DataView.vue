<script setup lang="ts">
import { reactive, ref, onMounted, onUnmounted, watch } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { api, key, errorText } from "../api";
import type { Stock, FetchJob } from "../types";
import DataBrowser from "../components/DataBrowser.vue";
const revision = ref(0);
const stocks = ref<Stock[]>([]),
  status = ref<Stock>(),
  job = ref<FetchJob>(),
  busy = ref(false),
  uploading = ref(false),
  error = ref("");
const form = reactive({
    stockCode: "000063",
    startDate: "2025-11-01",
    endDate: "2025-11-28",
    dataSource: "baostock",
  }),
  uploadType = ref("news"),
  file = ref<File>();
const types = [
  ["technical_indicators", "技术行情 CSV"],
  ["news", "新闻 CSV"],
  ["fundamentals_balance", "资产负债表 CSV"],
  ["fundamentals_income", "利润表 CSV"],
  ["fundamentals_cashflow", "现金流量表 CSV"],
  ["result", "涨跌幅 CSV"],
  ["train_memory_zip", "训练记忆 ZIP"],
  ["test_memory_zip", "测试记忆 ZIP"],
];
let fetchKey = key(),
  uploadKey = key(),
  timer: ReturnType<typeof setTimeout> | undefined,
  disposed = false;
watch(
  () => ({ ...form }),
  () => (fetchKey = key()),
  { deep: true },
);
watch(
  () => [uploadType.value, file.value, form.stockCode],
  () => (uploadKey = key()),
);
async function inspect() {
  try {
    status.value = await api.status(form.stockCode);
    error.value = "";
  } catch (e) {
    error.value = errorText(e);
  }
}
async function load() {
  try {
    stocks.value = (await api.stocks({ size: 100 })).items;
    revision.value++;
  } catch (e) {
    error.value = errorText(e);
  }
}
async function poll() {
  if (!job.value || disposed) return;
  try {
    job.value = await api.fetchJob(job.value.jobId);
    if (["SUBMITTING", "RUNNING"].includes(job.value.status))
      timer = setTimeout(poll, 2000);
    else {
      await inspect();
      await load();
    }
  } catch (e) {
    error.value = errorText(e);
  }
}
async function fetchData() {
  try {
    await ElMessageBox.confirm(
      "将更新这只股票的本地分析资料；已有任务运行时会被阻止。",
      "更新资料",
    );
    busy.value = true;
    job.value = await api.fetch({ ...form }, fetchKey);
    await poll();
  } catch (e) {
    if (e !== "cancel" && e !== "close") error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
function selected(event: Event) {
  file.value = (event.target as HTMLInputElement).files?.[0];
}
async function upload() {
  if (!file.value) {
    ElMessage.warning("请选择文件");
    return;
  }
  uploading.value = true;
  error.value = "";
  try {
    const data = new FormData();
    data.set("stockCode", form.stockCode);
    data.set("dataType", uploadType.value);
    data.set("file", file.value);
    const r = await api.upload(data, uploadKey);
    status.value = r.dataStatus;
    ElMessage.success(`已上传 ${r.fileName}`);
    await load();
  } catch (e) {
    error.value = errorText(e);
  } finally {
    uploading.value = false;
  }
}
onMounted(async () => {
  await load();
  await inspect();
});
onUnmounted(() => {
  disposed = true;
  if (timer) clearTimeout(timer);
});
</script>
<template>
  <div>
    <div class="page-heading">
      <div>
        <div class="eyebrow">DATA / 04</div>
        <h1>数据管理</h1>
        <p>浏览历史资料和新抓取的数据，检查数据覆盖，管理抓取记录。</p>
      </div>
      <el-button @click="load">刷新股票列表</el-button>
    </div>
    <el-alert
      v-if="error"
      :title="error"
      type="error"
      :closable="false"
      class="section-gap"
    />
    <DataBrowser :revision="revision" />
    <div class="panel">
      <div class="row-between">
        <h2>选择股票</h2>
        <span class="muted small">仅显示已登记资料，不是全市场搜索</span>
      </div>
      <div class="filter-row">
        <el-select
          v-model="form.stockCode"
          filterable
          allow-create
          default-first-option
          style="width: 280px"
          placeholder="选择或输入六位代码"
          @change="inspect"
          ><el-option
            v-for="s in stocks"
            :key="s.stockCode"
            :value="s.stockCode"
            :label="`${s.stockCode} · ${s.stockName}`" /></el-select
        ><el-button @click="inspect">检查资料</el-button
        ><el-tag
          v-if="status"
          :type="status.available ? 'success' : 'warning'"
          >{{ status.available ? "基础文件齐全" : "资料不完整" }}</el-tag
        >
      </div>
      <p v-if="status" class="muted">{{ status.message }}</p>
      <div v-if="status" class="data-checks">
        <span
          v-for="[label, ok] in [
            ['技术数据', status.hasTechnicalData],
            ['新闻', status.hasNewsData],
            ['三张财报', status.hasFundamentalData],
            ['涨跌幅', status.hasResultData],
            ['测试记忆', status.hasTestMemory],
          ]"
          :key="String(label)"
          :class="{ ready: ok }"
          >{{ ok ? "✓" : "○" }} {{ label }}</span
        >
      </div>
    </div>
    <div class="two-columns section-gap">
      <div class="panel">
        <div class="eyebrow">FETCH</div>
        <h2>获取资料</h2>
        <el-form label-position="top"
          ><el-form-item label="数据源"
            ><el-select v-model="form.dataSource"
              ><el-option
                label="BaoStock（含补充资料流程）"
                value="baostock" /><el-option
                label="Tushare"
                value="tushare" /></el-select
          ></el-form-item>
          <div class="two-columns">
            <el-form-item label="开始日期"
              ><el-date-picker
                v-model="form.startDate"
                type="date"
                value-format="YYYY-MM-DD"
                style="width: 100%" /></el-form-item
            ><el-form-item label="结束日期"
              ><el-date-picker
                v-model="form.endDate"
                type="date"
                value-format="YYYY-MM-DD"
                style="width: 100%"
            /></el-form-item>
          </div>
          <el-button type="primary" :loading="busy" @click="fetchData"
            >获取并保存资料</el-button
          ></el-form
        >
        <div v-if="job" class="job-summary">
          <el-tag>{{ job.status }}</el-tag>
          <p>
            {{ job.result?.message || job.errorMessage || "抓取任务处理中…" }}
          </p>
          <p v-if="job.result" class="small muted">
            行情 {{ job.result.marketRowCount }} 行 · 最新日期
            {{ job.result.latestDate || "未知" }}
          </p>
        </div>
      </div>
      <div class="panel">
        <div class="eyebrow">IMPORT</div>
        <h2>上传资料</h2>
        <el-form label-position="top"
          ><el-form-item label="资料类型"
            ><el-select v-model="uploadType"
              ><el-option
                v-for="[value, label] in types"
                :key="value"
                :label="label"
                :value="value" /></el-select></el-form-item
          ><el-form-item label="选择文件"
            ><input
              type="file"
              :accept="uploadType.endsWith('_zip') ? '.zip' : '.csv'"
              @change="selected" /></el-form-item
          ><el-button type="primary" :loading="uploading" @click="upload"
            >上传并校验</el-button
          ></el-form
        >
        <p class="small muted">
          单文件最多 20 MiB。上传会替换该股票对应资料；三张财报分别上传。记忆
          ZIP 需包含四个集合目录。
        </p>
      </div>
    </div>
  </div>
</template>

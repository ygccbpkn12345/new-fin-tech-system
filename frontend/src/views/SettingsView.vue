<script setup lang="ts">
import { reactive, ref, onMounted } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { api, errorText } from "../api";
import type { Settings } from "../types";
const current = ref<Settings>(),
  error = ref(""),
  busy = ref(false),
  apiKey = ref(""),
  tushareToken = ref("");
const llm = reactive({
  baseUrl: "",
  quickThinkLlm: "",
  deepThinkLlm: "",
  timeout: 120,
  maxRetries: 3,
});
const data = reactive({
  dataSource: "local_file",
  crawlUrl: "",
  dataDir: "",
  dataCache: "",
  resultDir: "",
});
function apply(s: Settings) {
  current.value = s;
  for (const k of Object.keys(llm) as (keyof typeof llm)[])
    Object.assign(llm, { [k]: s.llmConfig[k] });
  for (const k of Object.keys(data) as (keyof typeof data)[])
    data[k] = s.dataConfig[k];
  apiKey.value = "";
  tushareToken.value = "";
}
async function load() {
  try {
    apply(await api.settings());
    error.value = "";
  } catch (e) {
    error.value = errorText(e);
  }
}
async function save() {
  busy.value = true;
  error.value = "";
  try {
    const patch = {
      llmConfig: { ...llm, ...(apiKey.value ? { apiKey: apiKey.value } : {}) },
      dataConfig: {
        ...data,
        ...(tushareToken.value ? { tushareToken: tushareToken.value } : {}),
      },
    };
    apply(await api.saveSettings(patch));
    ElMessage.success("配置已保存，对之后的任务生效");
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
async function clear(which: "apiKey" | "tushareToken") {
  try {
    await ElMessageBox.confirm(
      "清除后将停止使用该凭据，包括环境配置的回退值。",
      "清除凭据",
    );
    apply(
      await api.saveSettings(
        which === "apiKey"
          ? { llmConfig: { clearApiKey: true } }
          : { dataConfig: { clearTushareToken: true } },
      ),
    );
    ElMessage.success("凭据已清除");
  } catch (e) {
    if (e !== "cancel" && e !== "close") error.value = errorText(e);
  }
}
onMounted(load);
</script>
<template>
  <div>
    <div class="page-heading">
      <div>
        <div class="eyebrow">CONFIGURATION / 06</div>
        <h1>系统配置</h1>
        <p>统一管理分析服务配置。已运行任务继续使用创建时的配置。</p>
      </div>
      <el-button
        type="primary"
        :loading="busy"
        :disabled="!current"
        @click="save"
        >保存配置</el-button
      >
    </div>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <div v-if="current" class="two-columns section-gap">
      <div class="panel">
        <div class="eyebrow">MODEL</div>
        <h2>模型连接</h2>
        <el-form label-position="top"
          ><el-form-item label="API 地址"
            ><el-input v-model="llm.baseUrl" /></el-form-item
          ><el-form-item label="快速模型"
            ><el-input v-model="llm.quickThinkLlm" /></el-form-item
          ><el-form-item label="深度模型"
            ><el-input v-model="llm.deepThinkLlm"
          /></el-form-item>
          <div class="two-columns">
            <el-form-item label="超时（秒）"
              ><el-input-number v-model="llm.timeout" :min="1" /></el-form-item
            ><el-form-item label="最大重试次数"
              ><el-input-number v-model="llm.maxRetries" :min="0"
            /></el-form-item>
          </div>
          <el-form-item label="替换 API Key"
            ><el-input
              v-model="apiKey"
              type="password"
              show-password
              autocomplete="new-password"
              placeholder="留空保留当前值，不填写脱敏占位符"
          /></el-form-item>
          <div class="row-between">
            <span class="small muted">{{
              current.llmConfig.apiKeyConfigured
                ? `已配置 ${current.llmConfig.maskedApiKey || ""}`
                : "未配置凭据"
            }}</span
            ><el-button
              text
              type="danger"
              :disabled="!current.llmConfig.apiKeyConfigured"
              @click="clear('apiKey')"
              >清除凭据</el-button
            >
          </div></el-form
        >
        <p class="small muted">
          模型调用模式由 Python
          服务启动配置决定。是否真实调用模型，以每份报告的模式标记为准。
        </p>
      </div>
      <div class="panel">
        <div class="eyebrow">DATA SOURCE</div>
        <h2>数据与目录</h2>
        <el-form label-position="top"
          ><el-form-item label="默认数据源"
            ><el-select v-model="data.dataSource"
              ><el-option label="MySQL 日线" value="mysql" /><el-option
                label="本地资料"
                value="local_file" /><el-option
                label="BaoStock"
                value="baostock" /><el-option
                label="Tushare"
                value="tushare" /></el-select></el-form-item
          ><el-form-item label="补充资料网址"
            ><el-input v-model="data.crawlUrl" /></el-form-item
          ><el-form-item label="资料目录"
            ><el-input v-model="data.dataDir" /></el-form-item
          ><el-form-item label="记忆目录"
            ><el-input v-model="data.dataCache" /></el-form-item
          ><el-form-item label="结果目录"
            ><el-input v-model="data.resultDir" /></el-form-item
          ><el-form-item label="替换 Tushare Token"
            ><el-input
              v-model="tushareToken"
              type="password"
              show-password
              autocomplete="new-password"
              placeholder="留空保留当前值"
          /></el-form-item>
          <div class="row-between">
            <span class="small muted">{{
              current.dataConfig.tushareTokenConfigured
                ? "已配置 Token"
                : "未配置 Token"
            }}</span
            ><el-button
              text
              type="danger"
              :disabled="!current.dataConfig.tushareTokenConfigured"
              @click="clear('tushareToken')"
              >清除 Token</el-button
            >
          </div></el-form
        >
      </div>
    </div>
    <el-empty
      v-else
      description="等待配置服务；请检查 Python 分析服务是否启动"
    />
  </div>
</template>

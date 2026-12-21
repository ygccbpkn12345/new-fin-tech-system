<script setup lang="ts">
import { ref, reactive, onMounted } from "vue";
import { ElMessage, ElMessageBox } from "element-plus";
import { api, errorText } from "../api";
import type { Algorithm } from "../types";
const items = ref<Algorithm[]>([]),
  tools = ref<
    { name: string; description: string; requiredParameters: string[] }[]
  >([]),
  error = ref(""),
  dialog = ref(false),
  editing = ref(false),
  busy = ref(false);
const form = reactive({
  name: "",
  description: "",
  parameters: "",
  kind: "python" as "python" | "http",
  localTool: "",
  url: "",
  method: "POST",
  timeoutSeconds: 10,
  requestMapping: "{}",
  responseMapping: "{}",
  summaryField: "",
});
async function load() {
  try {
    items.value = (await api.algorithms()).items;
    tools.value = (await api.localTools()).items;
    error.value = "";
  } catch (e) {
    error.value = errorText(e);
  }
}
function open(a?: Algorithm) {
  editing.value = !!a;
  Object.assign(form, {
    name: a?.name || "",
    description: a?.description || "",
    parameters: a?.requiredParameters?.join(", ") || "",
    kind: a?.kind || "python",
    localTool: a?.localTool || "",
    url: a?.http?.url || "",
    method: a?.http?.method || "POST",
    timeoutSeconds: a?.http?.timeoutSeconds || 10,
    requestMapping: JSON.stringify(a?.http?.requestMapping || {}, null, 2),
    responseMapping: JSON.stringify(a?.http?.responseMapping || {}, null, 2),
    summaryField: a?.http?.summaryField || "",
  });
  dialog.value = true;
}
function toolChanged() {
  const t = tools.value.find((t) => t.name === form.localTool);
  if (t) form.parameters = t.requiredParameters.join(", ");
}
async function save() {
  busy.value = true;
  try {
    const a: Algorithm = {
      name: form.name,
      description: form.description,
      requiredParameters: form.parameters.split(/[,，\s]+/).filter(Boolean),
      kind: form.kind,
      localTool: form.kind === "python" ? form.localTool : null,
      http:
        form.kind === "http"
          ? {
              url: form.url,
              method: form.method,
              timeoutSeconds: form.timeoutSeconds,
              requestMapping: JSON.parse(form.requestMapping),
              responseMapping: JSON.parse(form.responseMapping),
              summaryField: form.summaryField || null,
            }
          : null,
    };
    await api.saveAlgorithm(a, editing.value);
    dialog.value = false;
    ElMessage.success("工具已保存，下一轮聊天生效");
    await load();
  } catch (e) {
    ElMessage.error(errorText(e));
  } finally {
    busy.value = false;
  }
}
async function remove(a: Algorithm) {
  try {
    await ElMessageBox.confirm(
      "删除登记后，新一轮聊天将不能调用此工具；实现代码仍保留。",
      "删除工具",
    );
    await api.deleteAlgorithm(a.name);
    await load();
  } catch (e) {
    if (e !== "cancel" && e !== "close") ElMessage.error(errorText(e));
  }
}
onMounted(load);
</script>
<template>
  <div>
    <div class="page-heading">
      <div>
        <div class="eyebrow">TOOLS / 05</div>
        <h1>工具管理</h1>
        <p>管理智能对话可以调用的本地实现与 HTTP 工具。</p>
      </div>
      <el-button type="primary" @click="open()">＋ 注册工具</el-button>
    </div>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <div class="panel">
      <el-table :data="items" empty-text="没有已注册工具"
        ><el-table-column
          prop="name"
          label="名称"
          min-width="180"
        /><el-table-column
          prop="description"
          label="描述"
          min-width="260"
        /><el-table-column
          prop="kind"
          label="类型"
          width="100"
        /><el-table-column label="必填参数" min-width="190"
          ><template #default="{ row }">{{
            row.requiredParameters?.join(", ") || "无"
          }}</template></el-table-column
        ><el-table-column label="操作" width="160"
          ><template #default="{ row }"
            ><el-button text @click="open(row)">编辑</el-button
            ><el-button text type="danger" @click="remove(row)"
              >删除</el-button
            ></template
          ></el-table-column
        ></el-table
      >
    </div>
    <el-dialog
      v-model="dialog"
      :title="editing ? '编辑工具' : '注册工具'"
      width="650px"
      ><el-form label-position="top"
        ><div class="two-columns">
          <el-form-item label="名称"
            ><el-input
              v-model="form.name"
              :disabled="editing"
              maxlength="64" /></el-form-item
          ><el-form-item label="实现类型"
            ><el-select v-model="form.kind"
              ><el-option label="可信本地实现" value="python" /><el-option
                label="HTTP 服务"
                value="http" /></el-select
          ></el-form-item>
        </div>
        <el-form-item label="用途描述"
          ><el-input
            v-model="form.description"
            type="textarea"
            :rows="2"
            maxlength="2000" /></el-form-item
        ><el-form-item v-if="form.kind === 'python'" label="本地实现"
          ><el-select v-model="form.localTool" @change="toolChanged"
            ><el-option
              v-for="t in tools"
              :key="t.name"
              :label="t.name"
              :value="t.name" /></el-select></el-form-item
        ><el-form-item label="必填参数（逗号分隔）"
          ><el-input v-model="form.parameters" /></el-form-item
        ><template v-if="form.kind === 'http'"
          ><el-form-item label="固定服务地址"
            ><el-input v-model="form.url" placeholder="https://..."
          /></el-form-item>
          <div class="two-columns">
            <el-form-item label="请求方法"
              ><el-select v-model="form.method"
                ><el-option value="POST" /><el-option
                  value="GET" /></el-select></el-form-item
            ><el-form-item label="超时秒数"
              ><el-input-number
                v-model="form.timeoutSeconds"
                :min="1"
                :max="300"
            /></el-form-item>
          </div>
          <div class="two-columns">
            <el-form-item label="请求映射 JSON"
              ><el-input
                v-model="form.requestMapping"
                type="textarea"
                :rows="4" /></el-form-item
            ><el-form-item label="响应映射 JSON"
              ><el-input
                v-model="form.responseMapping"
                type="textarea"
                :rows="4"
            /></el-form-item>
          </div>
          <el-form-item label="摘要字段"
            ><el-input
              v-model="form.summaryField" /></el-form-item></template></el-form
      ><template #footer
        ><el-button @click="dialog = false">取消</el-button
        ><el-button type="primary" :loading="busy" @click="save"
          >保存工具</el-button
        ></template
      ></el-dialog
    >
  </div>
</template>

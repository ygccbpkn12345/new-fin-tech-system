<script setup lang="ts">
import { ref, reactive, onMounted } from "vue";
import { ElMessageBox, ElMessage } from "element-plus";
import { api, errorText } from "../api";
import type { Task } from "../types";
const rows = ref<Task[]>([]),
  total = ref(0),
  busy = ref(false),
  error = ref("");
const filter = reactive({
  keyword: "",
  status: "",
  analysisMode: "",
  page: 1,
  size: 20,
});
async function load() {
  busy.value = true;
  try {
    const p = await api.history({ ...filter });
    rows.value = p.items;
    total.value = p.total;
    error.value = "";
  } catch (e) {
    error.value = errorText(e);
  } finally {
    busy.value = false;
  }
}
async function archive(row: Task) {
  try {
    await ElMessageBox.confirm(
      "只删除历史展示记录，不删除分析资料和记忆。",
      "删除记录",
    );
    await api.archiveAnalysis(row.analysisId);
    ElMessage.success("记录已删除");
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
        <div class="eyebrow">ARCHIVE / 02</div>
        <h1>分析历史</h1>
        <p>保存在服务端的研究记录，刷新页面后仍可查询。</p>
      </div>
      <el-button @click="load" :loading="busy">刷新记录</el-button>
    </div>
    <div class="panel">
      <div class="filter-row">
        <el-input
          v-model="filter.keyword"
          placeholder="股票代码或名称"
          style="width: 240px"
          clearable
          @keyup.enter="
            filter.page = 1;
            load();
          "
        /><el-select
          v-model="filter.status"
          placeholder="全部状态"
          clearable
          style="width: 170px"
          ><el-option
            v-for="s in [
              'SUBMITTING',
              'RUNNING',
              'COMPLETED',
              'FAILED',
              'UNKNOWN',
              'INTERRUPTED',
            ]"
            :key="s"
            :label="s"
            :value="s" /></el-select
        ><el-select
          v-model="filter.analysisMode"
          clearable
          placeholder="全部模式"
          style="width: 140px"
          ><el-option label="真实模型" value="model" /><el-option
            label="演示分析"
            value="mock" /></el-select
        ><el-button
          type="primary"
          @click="
            filter.page = 1;
            load();
          "
          >查询</el-button
        >
      </div>
      <el-alert
        v-if="error"
        :title="error"
        type="error"
        :closable="false"
      /><el-table :data="rows" v-loading="busy" empty-text="还没有分析记录"
        ><el-table-column label="股票" min-width="170"
          ><template #default="{ row }"
            ><strong>{{ row.stockName }}</strong>
            <div class="small muted">{{ row.stockCode }}</div></template
          ></el-table-column
        ><el-table-column
          prop="analysisDate"
          label="分析日期"
          width="130"
        /><el-table-column
          prop="status"
          label="状态"
          min-width="130"
        /><el-table-column label="模式" width="110"
          ><template #default="{ row }"
            ><el-tag :type="row.analysisMode === 'mock' ? 'warning' : 'info'">{{
              row.analysisMode === "mock"
                ? "演示"
                : row.analysisMode === "model"
                  ? "模型"
                  : "待确认"
            }}</el-tag></template
          ></el-table-column
        ><el-table-column label="创建时间" min-width="175"
          ><template #default="{ row }">{{
            new Date(row.createdAt).toLocaleString()
          }}</template></el-table-column
        ><el-table-column label="操作" width="150"
          ><template #default="{ row }"
            ><RouterLink
              :to="{ path: '/analysis', query: { id: row.analysisId } }"
              class="text-link"
              >查看</RouterLink
            ><el-button text type="danger" @click="archive(row)"
              >删除</el-button
            ></template
          ></el-table-column
        ></el-table
      ><el-pagination
        v-model:current-page="filter.page"
        :page-size="filter.size"
        :total="total"
        layout="prev,pager,next,total"
        @current-change="load"
        class="pagination"
      />
    </div>
  </div>
</template>

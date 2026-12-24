<script setup lang="ts">
import { onMounted, onUnmounted } from "vue";
import { useWorkspace } from "./stores/workspace";
const workspace = useWorkspace();
const links = [
  ["/market", "行情", "行情中心"],
  ["/company", "研究", "公司研究"],
  ["/finance", "财报", "财务中心"],
  ["/announcements", "公告", "公告中心"],
  ["/news", "资讯", "新闻与政策"],
  ["/chain", "产业", "产业链研究"],
  ["/analysis", "01", "分析工作台"],
  ["/history", "02", "分析历史"],
  ["/chat", "03", "智能对话"],
  ["/data", "04", "数据管理"],
  ["/algorithms", "05", "工具管理"],
  ["/settings", "06", "系统配置"],
];
let timer: ReturnType<typeof setInterval>;
onMounted(() => {
  workspace.check();
  timer = setInterval(() => workspace.check(), 30000);
});
onUnmounted(() => clearInterval(timer));
</script>
<template>
  <div class="app-shell">
    <aside class="sidebar">
      <RouterLink class="brand" to="/analysis"
        ><span class="brand-mark">A</span
        ><span>Analyst<small>智能分析平台</small></span></RouterLink
      >
      <div class="nav-label">研究空间 / WORKSPACE</div>
      <nav>
        <RouterLink
          v-for="[path, n, label] in links"
          :key="path"
          :to="path"
          :class="{
            'router-link-active':
              (path === '/company' || path === '/finance') &&
              $route.path.startsWith(path + '/'),
          }"
          ><span>{{ n }}</span
          >{{ label }}</RouterLink
        >
      </nav>
      <div class="sidebar-foot">
        <span class="status-dot" :class="{ online: workspace.connected }"></span
        >{{ workspace.connected ? "Java 服务已连接" : "Java 服务未连接"
        }}<small>Vue · Java · Python</small>
      </div>
    </aside>
    <main>
      <header class="topbar">
        <span
          >智慧金融系统 <span class="slash">/</span>
          {{ $route.meta.title }}</span
        >
        <div class="connection">
          <span
            class="status-dot"
            :class="{ online: workspace.workerUp }"
          ></span
          >{{ workspace.workerUp ? "分析引擎在线" : "分析引擎未连接"
          }}<button @click="workspace.check">检查连接</button>
        </div>
      </header>
      <div class="page-container"><RouterView /></div>
      <footer>独立智能分析工作区 · 报告与交易执行分开管理</footer>
    </main>
  </div>
</template>

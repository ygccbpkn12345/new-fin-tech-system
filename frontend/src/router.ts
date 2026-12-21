import { createRouter, createWebHistory } from "vue-router";
import AnalysisView from "./views/AnalysisView.vue";
export default createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/market', component: () => import('./views/MarketView.vue'), meta: { title: '行情中心' } },
    { path: "/", redirect: "/analysis" },
    {
      path: "/analysis",
      component: AnalysisView,
      meta: { title: "分析工作台" },
    },
    {
      path: "/history",
      component: () => import("./views/HistoryView.vue"),
      meta: { title: "分析历史" },
    },
    {
      path: "/chat",
      component: () => import("./views/ChatView.vue"),
      meta: { title: "智能对话" },
    },
    {
      path: "/data",
      component: () => import("./views/DataView.vue"),
      meta: { title: "数据管理" },
    },
    {
      path: "/algorithms",
      component: () => import("./views/AlgorithmsView.vue"),
      meta: { title: "工具管理" },
    },
    {
      path: "/settings",
      component: () => import("./views/SettingsView.vue"),
      meta: { title: "系统配置" },
    },
  ],
});

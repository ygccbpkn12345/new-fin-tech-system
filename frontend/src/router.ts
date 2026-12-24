import { createRouter, createWebHistory } from "vue-router";

export default createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: "/chain/:code?",
      meta: { title: "产业链研究" },
      component: () => import("./views/ChainView.vue"),
    },
    {
      path: "/news",
      meta: { title: "新闻与政策" },
      component: () => import("./views/NewsView.vue"),
    },
    {
      path: "/announcements",
      meta: { title: "公告中心" },
      component: () => import("./views/AnnouncementsView.vue"),
    },
    {
      path: "/finance/:code?",
      component: () => import("./views/FinanceView.vue"),
      meta: { title: "财务中心" },
    },
    {
      path: "/company/:code?",
      component: () => import("./views/CompanyView.vue"),
      meta: { title: "公司研究" },
    },
    {
      path: "/market",
      component: () => import("./views/MarketView.vue"),
      meta: { title: "行情中心" },
    },
    { path: "/", redirect: "/analysis" },
    {
      path: "/analysis",
      component: () => import("./views/AnalysisView.vue"),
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

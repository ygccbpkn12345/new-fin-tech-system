<script setup lang="ts">
import { ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { call } from "../api";

interface Notice {
  id: string;
  code: string;
  name: string;
  day: string;
  title: string;
  category: string;
  major: boolean;
  pdf: string | null;
}
interface Results {
  items: Notice[];
  total: number;
  state: string;
  updated: string | null;
}
const route = useRoute(),
  router = useRouter();
const q = ref(""),
  category = ref(""),
  major = ref(false),
  start = ref(""),
  end = ref(""),
  page = ref(1);
const results = ref<Results>(),
  busy = ref(false),
  error = ref("");
const categories = [
  "定期报告",
  "并购重组",
  "风险事项",
  "股权变动",
  "经营事项",
  "业绩披露",
  "分红融资",
  "公司治理",
  "其他",
];
const states: Record<string, string> = {
  WAITING: "等待首次同步",
  COMPLETED: "同步完成",
  FAILED: "上次同步失败",
  RUNNING: "正在同步",
  INTERRUPTED: "上次同步中断",
};
let serial = 0;
function search(n = 1) {
  const query = {
    q: q.value.trim() || undefined,
    category: category.value || undefined,
    major: major.value ? "true" : undefined,
    start: start.value || undefined,
    end: end.value || undefined,
    page: n > 1 ? String(n) : undefined,
  };
  const to = { path: "/announcements", query };
  if (router.resolve(to).fullPath === route.fullPath) void load();
  else void router.push(to);
}
async function load() {
  const id = ++serial;
  const query = route.query;
  q.value = String(query.q || "");
  category.value = String(query.category || "");
  major.value = query.major === "true";
  start.value = String(query.start || "");
  end.value = String(query.end || "");
  page.value = Number(query.page || 1);
  busy.value = true;
  error.value = "";
  results.value = undefined;
  try {
    const params = new URLSearchParams({
      q: q.value,
      category: category.value,
      major: String(major.value),
      page: String(page.value),
    });
    if (start.value) params.set("start", start.value);
    if (end.value) params.set("end", end.value);
    const data = await call<Results>("/announcements?" + params);
    if (serial === id) results.value = data;
  } catch (e) {
    if (serial === id)
      error.value = e instanceof Error ? e.message : "查询失败";
  } finally {
    if (serial === id) busy.value = false;
  }
}
watch(() => route.fullPath, load, { immediate: true });
</script>
<template>
  <section class="notices">
    <div class="page-heading">
      <div>
        <div class="eyebrow">DISCLOSURES</div>
        <h1>公告中心</h1>
      </div>
      <small v-if="results"
        >巨潮资讯 · {{ states[results.state] }}
        {{ results.updated?.slice(0, 16).replace("T", " ") }}</small
      >
    </div>
    <form @submit.prevent="search()">
      <div class="tools">
        <input
          v-model="q"
          type="search"
          maxlength="100"
          placeholder="公告标题、股票代码、名称或拼音"
          aria-label="搜索公告"
        />
        <label
          >从 <input v-model="start" type="date" aria-label="开始日期"
        /></label>
        <label
          >至 <input v-model="end" type="date" aria-label="结束日期"
        /></label>
        <button class="submit">查询</button
        ><RouterLink
          to="/announcements"
          @click="route.fullPath === '/announcements' && load()"
          >重置</RouterLink
        >
      </div>
      <div class="filters">
        <button
          v-for="kind in ['', ...categories]"
          :key="kind"
          type="button"
          :aria-pressed="category === kind"
          @click="
            category = kind;
            search();
          "
        >
          {{ kind || "全部" }}
        </button>
      </div>
    </form>
    <div class="summary">
      <strong>公告列表　{{ results?.total.toLocaleString() ?? "—" }} 条</strong
      ><label
        ><input v-model="major" type="checkbox" @change="search()" />
        仅看重大事项</label
      >
    </div>
    <p>
      分类参考巨潮标签和标题，重大事项按标题关键词识别，可能漏标或误标，请以原文为准。点击标题查看
      PDF。
    </p>
    <div v-if="error || busy || !results?.items.length" class="empty">
      {{ error || (busy ? "正在查询…" : "暂无匹配公告") }}
    </div>
    <article v-for="r in results?.items" :key="r.code + r.id">
      <time>{{ r.day }}</time>
      <RouterLink class="company" :to="'/company/' + r.code"
        >{{ r.name }}<small>{{ r.code }}</small></RouterLink
      >
      <span :class="{ important: r.major }">{{ r.category }}</span>
      <a
        v-if="r.pdf"
        class="title"
        :href="'/api/v1/announcements/' + r.id + '/pdf'"
        target="_blank"
        rel="noopener"
        >{{ r.title }}</a
      >
      <strong v-else>{{ r.title }}</strong>
      <a
        v-if="r.pdf"
        class="original"
        :href="'https://static.cninfo.com.cn/' + r.pdf"
        target="_blank"
        rel="noopener noreferrer"
        >巨潮原文 ↗</a
      >
      <a
        v-else
        :href="
          'https://www.cninfo.com.cn/new/disclosure/detail?stockCode=' +
          r.code +
          '&announcementId=' +
          r.id
        "
        target="_blank"
        rel="noopener"
        >公告详情 ↗</a
      >
    </article>
    <div class="pager" v-if="results && results.total > 20">
      <button :disabled="page <= 1" @click="search(page - 1)">上一页</button
      >{{ page }} / {{ Math.ceil(results.total / 20)
      }}<button
        :disabled="page * 20 >= results.total"
        @click="search(page + 1)"
      >
        下一页
      </button>
    </div>
  </section>
</template>
<style scoped>
.notices {
  color: #153b34;
  min-width: 0;
}
form,
.empty,
article {
  background: white;
  border: 1px solid #dce6df;
}
form {
  padding: 20px;
  border-radius: 12px;
  border-top: 3px solid #c09953;
}
.tools,
.filters,
.summary,
.pager {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}
.tools input {
  border: 1px solid #ccd9d3;
  padding: 10px;
  border-radius: 6px;
  font: inherit;
  min-width: 0;
  color: #183c33;
}
input[type="search"] {
  flex: 1;
  min-width: 220px;
}
button {
  background: transparent;
  color: inherit;
  border: 0;
  border-radius: 6px;
  padding: 8px 12px;
  font: inherit;
  cursor: pointer;
}
button:hover,
.pager button,
span {
  background: #edf5f0;
}
button[aria-pressed="true"],
.submit {
  background: #115846;
  color: white;
}
button:disabled {
  opacity: 0.45;
  cursor: default;
}
.filters {
  gap: 4px;
  margin-top: 16px;
  font-size: 13px;
}
.summary {
  justify-content: space-between;
  margin-top: 24px;
}
input[type="checkbox"] {
  accent-color: #12664f;
}
small,
p,
time {
  font-size: 12px;
  color: #58716a;
}
article {
  display: grid;
  grid-template-columns: 92px 120px 80px minmax(0, 1fr) 82px;
  align-items: center;
  gap: 12px;
  padding: 15px 18px;
  border-bottom: 0;
}
article:last-of-type {
  border-bottom: 1px solid #dce6df;
}
article:hover {
  background: #f8fbf8;
}
a {
  color: #116750;
  text-decoration: none;
}
a:hover {
  text-decoration: underline;
}
.company small {
  display: block;
  margin-top: 3px;
}
span {
  padding: 5px 8px;
  font-size: 12px;
  text-align: center;
  border-radius: 5px;
}
.important {
  color: #905512;
  background: #fff3df;
}
.title {
  color: #122f29;
  font-weight: 600;
  line-height: 1.65;
  overflow-wrap: anywhere;
}
.original {
  font-size: 13px;
}
.pager,
.empty {
  padding: 22px;
  justify-content: center;
  text-align: center;
}
@media (max-width: 960px) {
  article {
    grid-template-columns: 1fr auto;
    gap: 8px;
  }
  .company {
    grid-row: 1;
    grid-column: 1;
  }
  .company small {
    display: inline;
    margin-left: 6px;
  }
  time {
    grid-column: 2;
    text-align: right;
  }
  .title,
  article strong {
    grid-column: 1/-1;
    grid-row: 2;
  }
  span {
    justify-self: start;
  }
  input[type="search"] {
    flex-basis: 100%;
  }
  .tools {
    gap: 8px;
  }
  .tools input {
    padding: 6px;
  }
}
</style>

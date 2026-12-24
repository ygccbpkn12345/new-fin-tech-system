<script setup lang="ts">
import { ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { call } from "../api";
type News = {
  id: string;
  kind: string;
  title: string;
  summary: string;
  source: string;
  url: string;
  published: string;
  companies: string[];
  sectors: string[];
};
type Page = {
  items: News[];
  total: number;
  sectors: string[];
  feeds: { channel: string; state: string; checked: string; added: number }[];
};
const route = useRoute(),
  router = useRouter();
const q = ref(""),
  kind = ref(""),
  sector = ref(""),
  code = ref(""),
  start = ref(""),
  end = ref(""),
  page = ref(1);
const result = ref<Page>(),
  loading = ref(false),
  error = ref("");
let seq = 0;
function search(n = 1) {
  const query = {
    q: q.value.trim() || undefined,
    kind: kind.value || undefined,
    sector: sector.value || undefined,
    code: code.value || undefined,
    start: start.value || undefined,
    end: end.value || undefined,
    page: n > 1 ? String(n) : undefined,
  };
  const target = { path: "/news", query };
  if (router.resolve(target).fullPath === route.fullPath) void load();
  else void router.push(target);
}
async function load() {
  const id = ++seq;
  const query = route.query;
  q.value = String(query.q || "");
  kind.value = String(query.kind || "");
  sector.value = String(query.sector || "");
  code.value = String(query.code || "");
  start.value = String(query.start || "");
  end.value = String(query.end || "");
  page.value = Number(query.page || 1);
  const params = new URLSearchParams({
    q: q.value,
    kind: kind.value,
    sector: sector.value,
    code: code.value,
    page: String(page.value),
  });
  if (start.value) params.set("start", start.value);
  if (end.value) params.set("end", end.value);
  loading.value = true;
  error.value = "";
  try {
    const data = await call<Page>("/news?" + params);
    if (id === seq) result.value = data;
  } catch (e) {
    if (id === seq) error.value = e instanceof Error ? e.message : "加载失败";
  } finally {
    if (id === seq) loading.value = false;
  }
}
watch(() => route.fullPath, load, { immediate: true });
function reset() {
  if (route.fullPath === "/news") void load();
  else void router.push("/news");
}
</script>
<template>
  <section class="press">
    <div class="page-heading">
      <div>
        <div class="eyebrow">MARKET BULLETIN</div>
        <h1>新闻与政策</h1>
      </div>
      <button @click="load">刷新列表 ↻</button>
    </div>
    <form @submit.prevent="search()">
      <div class="controls">
        <input
          type="search"
          placeholder="标题、摘要、公司名称或代码"
          aria-label="搜索新闻"
          v-model="q"
          maxlength="100"
        />
        <select aria-label="行业筛选" v-model="sector" @change="search()">
          <option value="">全部行业</option>
          <option v-for="s in result?.sectors" :key="s">{{ s }}</option>
        </select>
        <input type="date" aria-label="开始日期" v-model="start" />至<input
          type="date"
          aria-label="结束日期"
          v-model="end"
        />
        <button class="primary">查询</button
        ><button type="button" @click="reset">重置</button>
      </div>
      <div class="tabs">
        <button
          v-for="k in ['', '财经', '行业', '政策']"
          :key="k"
          type="button"
          :aria-pressed="kind === k"
          @click="
            kind = k;
            search();
          "
        >
          {{ k === "" ? "全部资讯" : k === "政策" ? "政策文件" : k + "新闻" }}
        </button>
        <button
          v-if="code"
          type="button"
          @click="
            code = '';
            search();
          "
        >
          {{ code }} 及所属行业 ×
        </button>
        <small v-if="result">{{ result.total.toLocaleString() }} 条</small>
      </div>
    </form>
    <div class="columns">
      <main aria-live="polite">
        <p class="empty" v-if="error || loading || !result?.items.length">
          {{ error || (loading ? "查询中…" : "暂无匹配资讯") }}
        </p>
        <article v-for="r in loading || error ? [] : result?.items" :key="r.id">
          <div class="byline">
            <b :class="{ policy: r.kind === '政策' }">{{ r.kind }}</b
            ><time>{{
              r.published
                .replace("T", " ")
                .slice(0, r.kind === "政策" ? 10 : 16)
            }}</time
            >{{ r.source }}
          </div>
          <h2>
            <a :href="r.url" target="_blank" rel="noopener noreferrer"
              >{{ r.title }} ↗</a
            >
          </h2>
          <p v-if="r.summary && r.summary !== r.title">{{ r.summary }}</p>
          <div class="tags">
            <RouterLink
              v-for="company in r.companies"
              :key="company"
              :to="'/company/' + company.slice(0, 6)"
              >{{ company }} ↗</RouterLink
            >
            <button
              v-for="s in r.sectors"
              :key="s"
              @click="
                sector = s;
                search();
              "
            >
              {{ s }}
            </button>
          </div>
        </article>
        <div
          v-if="result && result.total > 20 && !error && !loading"
          class="pager"
        >
          <button :disabled="page === 1" @click="search(page - 1)">
            上一页</button
          >{{ page }} / {{ Math.ceil(result.total / 20)
          }}<button
            :disabled="page * 20 >= result.total"
            @click="search(page + 1)"
          >
            下一页
          </button>
        </div>
      </main>
      <aside>
        <h3>来源与同步</h3>
        <div v-for="feed in result?.feeds" :key="feed.channel" class="feed">
          <strong>{{ feed.channel }}</strong
          ><small :class="{ failed: feed.state !== 'COMPLETED' }">{{
            feed.state === "COMPLETED"
              ? "新增 " + feed.added + " 条"
              : "同步失败"
          }}</small
          ><time>{{ feed.checked.slice(0, 16) }}</time>
        </div>
        <p v-if="!result?.feeds.length">等待首轮同步</p>
        <p>每 15 分钟检查一次。点击标题阅读原文。</p>
        <h3>关联说明</h3>
        <p>
          公司标签依据标题和摘要中的名称或代码匹配。行业标签来自公司档案和关键词，可能误匹配。行业消息不一定涉及该公司。
        </p>
      </aside>
    </div>
  </section>
</template>
<style scoped>
.press {
  color: #153c33;
}
form,
main,
aside {
  background: white;
  border: 1px solid #d9e3db;
  border-radius: 12px;
  min-width: 0;
}
form {
  padding: 18px 20px 0;
  border-top: 3px solid #bd9959;
}
.controls,
.tabs,
.byline,
.tags,
.pager {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
input,
select,
button {
  font: inherit;
  color: inherit;
  padding: 8px 10px;
  background: white;
  border: 1px solid #cbdad2;
  border-radius: 6px;
  min-width: 0;
}
input[type="search"] {
  flex: 1;
  min-width: 180px;
}
button {
  cursor: pointer;
}
button:hover,
.primary {
  background: #125644;
  color: white;
}
button:disabled {
  opacity: 0.4;
  cursor: default;
}
.tabs {
  margin-top: 12px;
}
.tabs button {
  border: none;
  border-radius: 0;
  padding: 12px 8px;
  border-bottom: 3px solid transparent;
}
.tabs button[aria-pressed="true"] {
  border-color: #b88d45;
  font-weight: 700;
}
.tabs small {
  margin-left: auto;
}
.columns {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 238px;
  gap: 18px;
  margin-top: 18px;
  align-items: start;
}
article,
.empty,
aside {
  padding: 20px 24px;
}
article {
  border-bottom: 1px solid #ebefeb;
}
.byline,
time,
small {
  font-size: 12px;
  color: #61756e;
}
b,
.tags button,
.tags a {
  padding: 4px 8px;
  border-radius: 5px;
  background: #e9f4ee;
  color: #12614d;
  font-size: 12px;
  border: 0;
}
.policy {
  background: #fcf1db;
  color: #95591b;
}
h2 {
  font-size: 18px;
  line-height: 1.55;
  margin: 10px 0 6px;
  overflow-wrap: anywhere;
}
a {
  text-decoration: none;
  color: inherit;
}
a:hover {
  text-decoration: underline;
}
p {
  font-size: 14px;
  color: #536761;
  line-height: 1.7;
  margin: 6px 0 12px;
  overflow-wrap: anywhere;
}
article p {
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.tags button {
  background: #f3f4ef;
  color: #556154;
}
h3 {
  font-size: 16px;
  margin: 0 0 12px;
}
.feed {
  display: grid;
  grid-template-columns: 1fr auto;
  gap: 6px;
  padding: 10px 0;
  border-bottom: 1px solid #e6ebe7;
}
.feed time {
  grid-column: 1/-1;
}
.failed {
  color: #b63c26;
}
.pager {
  padding: 18px;
  justify-content: center;
}
@media (max-width: 950px) {
  .columns {
    grid-template-columns: minmax(0, 1fr);
  }
  article,
  aside,
  form {
    padding: 14px;
  }
  input[type="search"] {
    flex-basis: 100%;
  }
  .tabs {
    gap: 0;
  }
  .tabs button {
    padding: 9px 5px;
  }
  input,
  select {
    padding: 6px;
  }
  h2 {
    font-size: 16px;
  }
}
</style>

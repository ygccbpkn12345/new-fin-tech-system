<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { call, errorText } from "../api";
interface Company {
  code: string;
  name: string;
  segment: string;
  links: number;
}
interface Edge {
  direction: "up" | "down";
  name: string;
  code: string | null;
  segment: string | null;
  year: number;
  issuer: string;
  reporter: string;
  side: string;
  position: number;
  share: number | null;
  published: string;
  url: string;
  noticeId: string;
}
interface Data {
  company: Company;
  edges: Edge[];
  reports: { year: number; state: string; anonymous: number; url: string }[];
  years: number[];
}
interface Search {
  items: Company[];
  stats: {
    reports: number;
    relations: number;
    issuers: number;
    lastRun: string;
    state: string;
  };
}
interface Article {
  id: string;
  title: string;
  url: string;
  published: string;
  kind: string;
}
const route = useRoute(),
  router = useRouter();
const code = computed(() => String(route.params.code || "300393"));
const query = ref(""),
  filter = ref(""),
  result = ref<Search>(),
  detail = ref<Data>(),
  year = ref(0),
  selected = ref<Edge>(),
  error = ref(""),
  loading = ref(false);
const stories = ref<Article[]>([]),
  policies = ref<Article[]>([]),
  feedError = ref(""),
  waiting = ref(false);
const direction = ref(""),
  sides = ["up", "down"] as const;
const state: Record<string, string> = {
  READY: "已提取具名关系",
  ANONYMOUS: "未识别到具名企业",
  NO_TABLE: "未识别到标准排名表",
  FAILED: "获取失败，等待重试",
  REVIEW: "存在多套或重复排名，待核对",
};
const report = computed(() =>
  detail.value?.reports.find((r) => r.year === year.value),
);
const edges = computed(
  () =>
    detail.value?.edges.filter(
      (e) =>
        e.year === year.value &&
        (!direction.value || e.direction === direction.value) &&
        [e.name, e.code, e.segment].join(" ").includes(filter.value.trim()),
    ) || [],
);
const groups = computed(() =>
  sides.map((side) => edges.value.filter((e) => e.direction === side)),
);
const focus = computed(() => selected.value || edges.value[0]);
const metric = (e: Edge) => (e.side === "supplier" ? "采购" : "销售");
const pct = (e: Edge) => (e.share === null ? "占比未识别" : e.share + "%");
const syncLabels: Record<string, string> = {
  RUNNING: "正在同步",
  PARTIAL: "部分失败，等待重试",
  COMPLETED: "同步完成",
  INTERRUPTED: "同步中断",
  FAILED: "同步失败",
};
const newsParam = computed(() =>
  selected.value
    ? selected.value.code
      ? "code=" + selected.value.code
      : "q=" + encodeURIComponent(selected.value.name)
    : "code=" + code.value,
);
let searchSeq = 0,
  seq = 0,
  feedSeq = 0;
async function search() {
  const current = ++searchSeq;
  try {
    const data = await call<Search>(
      "/chain?q=" + encodeURIComponent(query.value),
    );
    if (current === searchSeq) {
      result.value = data;
      error.value = "";
    }
  } catch (e) {
    if (current === searchSeq) error.value = errorText(e);
  }
}
async function open() {
  const current = ++seq;
  loading.value = true;
  detail.value = undefined;
  selected.value = undefined;
  error.value = "";
  direction.value = "";
  filter.value = "";
  try {
    const data = await call<Data>("/chain/" + encodeURIComponent(code.value));
    if (current === seq) {
      detail.value = data;
      year.value = data.years[0] || 0;
    }
  } catch (e) {
    if (current === seq) error.value = errorText(e);
  } finally {
    if (current === seq) loading.value = false;
  }
}
async function feed() {
  const current = ++feedSeq;
  feedError.value = "";
  waiting.value = true;
  stories.value = [];
  policies.value = [];
  try {
    const get = async (kind: string) =>
      (
        await call<{ items: Article[] }>(
          "/news?" + newsParam.value + "&kind=" + kind,
        )
      ).items;
    const [a, b, p] = await Promise.all([
      get("行业"),
      get("财经"),
      get("政策"),
    ]);
    if (current === feedSeq) {
      stories.value = [...a, ...b]
        .sort((x, y) => y.published.localeCompare(x.published))
        .slice(0, 5);
      policies.value = p.slice(0, 5);
    }
  } catch (e) {
    if (current === feedSeq) feedError.value = errorText(e);
  } finally {
    if (current === feedSeq) waiting.value = false;
  }
}
watch([year, direction, filter], () => {
  selected.value = undefined;
});
watch(code, open, { immediate: true });
watch(newsParam, feed, { immediate: true });
void search();
</script>
<template>
  <section class="chain">
    <div class="page-heading">
      <div>
        <div class="eyebrow">SUPPLY CHAIN</div>
        <h1>产业链研究</h1>
      </div>
      <small v-if="result"
        >已核对 {{ result.stats.reports }} 份年报 ·
        {{ result.stats.issuers }} 家披露方 ·
        {{ result.stats.relations }} 条具名关系
        <span
          v-if="result.stats.state"
          style="display: block; text-align: right; margin-top: 5px"
          >{{ syncLabels[result.stats.state] || result.stats.state
          }}<template v-if="result.stats.lastRun">
            · 上次结束 {{ result.stats.lastRun.slice(0, 16) }}</template
          ></span
        ></small
      >
    </div>
    <div class="layout">
      <aside>
        <form @submit.prevent="search">
          <input
            aria-label="查找企业"
            v-model="query"
            type="search"
            placeholder="企业、代码、行业或交易方"
          /><button>查找</button>
        </form>
        <small
          >{{ query ? "匹配的上市公司" : "有披露记录的公司" }} · 关系数</small
        >
        <div class="choices">
          <RouterLink
            v-for="s in result?.items"
            :key="s.code"
            :class="{ active: code === s.code }"
            :to="'/chain/' + s.code"
            ><span
              >{{ s.name }}<small>{{ s.code }} · {{ s.segment }}</small></span
            ><b>{{ s.links }}</b></RouterLink
          >
          <p v-if="result && !result.items.length">没有匹配公司</p>
        </div>
      </aside>
      <div class="body">
        <p v-if="loading || error">{{ error || "正在查询年报…" }}</p>
        <template v-if="detail">
          <div class="board">
            <header>
              <div>
                <h2>
                  {{ detail.company.name }} <small>{{ code }}</small>
                </h2>
                <RouterLink :to="'/company/' + code"
                  >{{ detail.company.segment }} · 公司档案 ↗</RouterLink
                >
              </div>
              <select v-if="year" v-model="year" aria-label="报告年度">
                <option v-for="y in detail.years" :key="y" :value="y">
                  {{ y }} 年报
                </option>
              </select>
            </header>
            <div class="filters">
              <button
                v-for="d in ['', ...sides]"
                :key="d"
                :aria-pressed="direction === d"
                @click="direction = d"
              >
                {{
                  d === "up" ? "供应商" : d === "down" ? "客户" : "全部关系"
                }}</button
              ><input
                type="search"
                v-model="filter"
                aria-label="筛选交易方"
                placeholder="筛选名称、代码或行业"
              />
            </div>
            <div class="graph">
              <div
                v-for="(side, i) in sides"
                :key="side"
                :class="['branch', side]"
              >
                <h3>
                  {{ i ? "下游客户" : "上游供应商" }} · {{ groups[i].length }}
                </h3>
                <div class="nodes">
                  <button
                    v-for="e in groups[i]"
                    :key="e.issuer + e.side + e.position"
                    :class="{ chosen: focus === e }"
                    @click="selected = e"
                  >
                    {{ e.name
                    }}<small
                      >{{ e.reporter }} · {{ metric(e) }} {{ pct(e) }}</small
                    >
                  </button>
                  <small v-if="!groups[i].length">无匹配具名记录</small>
                </div>
              </div>
              <div class="hub">
                <strong>{{ detail.company.name }}</strong
                ><small>{{ code }}</small
                ><small>{{ detail.company.segment }}</small>
              </div>
            </div>
            <div class="caption">
              按供货方向从上游指向下游。点击企业查看依据及相关资讯，比例均以披露方为准。
            </div>
            <p v-if="report">
              本公司年报 · {{ state[report.state]
              }}<template v-if="report.anonymous"
                >，另有 {{ report.anonymous }} 个匿名或未识别名次</template
              >
              <a
                v-if="report.url"
                :href="report.url"
                target="_blank"
                rel="noopener noreferrer"
                >查看年报 ↗</a
              >
            </p>
            <p v-else>本公司年报尚未收录。空白不代表没有业务往来。</p>
          </div>
          <div class="proof" v-if="focus">
            <h3>披露依据 · {{ focus.name }}</h3>
            <p>
              {{ focus.reporter }}（{{ focus.issuer }}）于
              {{ focus.published }} 披露的 {{ focus.year }} 年报将{{
                focus.issuer === code ? focus.name : detail.company.name
              }}列为第 {{ focus.position }} 大{{
                focus.side === "supplier" ? "供应商" : "客户"
              }}<template v-if="focus.share !== null"
                >，占该披露方年度{{ metric(focus) }}额的
                {{ pct(focus) }}</template
              >。
            </p>
            <div class="links">
              <a :href="focus.url" target="_blank" rel="noopener noreferrer"
                >新浪年报表格 ↗</a
              >
              <a
                :href="'/api/v1/announcements/' + focus.noticeId + '/pdf'"
                target="_blank"
                rel="noopener"
                >巨潮 PDF ↗</a
              >
              <button
                v-if="focus.code"
                @click="router.push('/chain/' + focus.code)"
              >
                以该企业为中心 →
              </button>
            </div>
          </div>
          <header class="related">
            <h3>关联资讯 · {{ selected?.name || detail.company.name }}</h3>
            <button v-if="selected" @click="selected = undefined">
              返回中心企业</button
            ><RouterLink :to="'/news?' + newsParam">更多资讯 →</RouterLink>
          </header>
          <small
            >{{
              selected && !selected.code
                ? "未匹配上市代码，按企业全名搜索。"
                : "含所属行业动态。"
            }}资讯按最新发布时间显示，不限于报告年度。</small
          >
          <p v-if="feedError || waiting">{{ feedError || "查询中…" }}</p>
          <div class="feeds" v-else>
            <div v-for="(list, i) in [stories, policies]" :key="i">
              <h3>{{ i ? "相关政策" : "相关新闻" }}</h3>
              <a
                v-for="item in list"
                :key="item.id"
                :href="item.url"
                target="_blank"
                rel="noopener noreferrer"
                ><small>{{ item.published.slice(0, 10) }}</small
                >{{ item.title }} ↗</a
              >
              <p v-if="!list.length">暂无匹配记录</p>
            </div>
          </div>
        </template>
      </div>
    </div>
  </section>
</template>
<style scoped>
.chain {
  color: #173b35;
}
.layout,
.feeds {
  display: grid;
  grid-template-columns: 254px minmax(0, 1fr);
  gap: 18px;
  align-items: start;
}
aside,
.board,
.proof,
.feeds > div {
  background: white;
  border: 1px solid #dce6df;
  border-radius: 12px;
  padding: 18px;
  min-width: 0;
}
aside {
  padding: 14px;
}
form,
.filters,
.links,
header {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
}
form {
  flex-wrap: nowrap;
  margin-bottom: 12px;
}
input,
button,
select {
  min-width: 0;
  font: inherit;
  background: #fff;
  color: inherit;
  border: 1px solid #cfddd6;
  border-radius: 7px;
  padding: 8px;
  cursor: pointer;
}
input {
  flex: 1;
  cursor: text;
  font-size: 13px;
}
button:hover,
button[aria-pressed="true"],
form button {
  background: #125544;
  color: white;
}
small,
.caption,
p {
  font-size: 12px;
  color: #60746d;
  line-height: 1.65;
}
a {
  color: #146855;
  text-decoration: none;
}
a:hover {
  text-decoration: underline;
}
.choices {
  max-height: 700px;
  overflow: auto;
  margin-top: 10px;
}
.choices a {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 11px;
  border-bottom: 1px solid #eef1ed;
}
.choices small,
.graph small,
.feeds small {
  display: block;
}
.active,
.chosen {
  background: #edf7f2;
  border-color: #198467;
}
.body {
  min-width: 0;
}
.board {
  border-top: 3px solid #c29a58;
}
header {
  justify-content: space-between;
}
h2,
h3 {
  margin: 0 0 6px;
}
h3 {
  font-size: 14px;
}
.filters {
  margin: 18px 0 10px;
  font-size: 13px;
}
.filters input {
  max-width: 240px;
  margin-left: auto;
}
.graph {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 24% minmax(0, 1fr);
  gap: 5%;
  align-items: center;
  background:
    radial-gradient(#dce6df 1px, transparent 1px) 0 0/15px 15px,
    #f7faf7;
  padding: 16px;
  border-radius: 10px;
}
.up {
  grid-column: 1;
  grid-row: 1;
}
.down {
  grid-column: 3;
  grid-row: 1;
}
.nodes {
  display: grid;
  gap: 8px;
  max-height: 380px;
  overflow: auto;
}
.nodes button {
  font-size: 13px;
  text-align: left;
  overflow-wrap: anywhere;
}
.nodes button:hover small {
  color: white;
}
.hub {
  position: relative;
  grid-column: 2;
  grid-row: 1;
  text-align: center;
  padding: 16px 4px;
  background: #123d34;
  border-radius: 9px;
  color: #fff;
}
.hub small {
  color: #c6dfd3;
}
.hub:before,
.hub:after {
  content: "→";
  position: absolute;
  top: 50%;
  transform: translateY(-50%);
  font-size: 20px;
  color: #957037;
  width: 23%;
}
.hub:before {
  right: 100%;
}
.hub:after {
  left: 100%;
}
.proof {
  margin-top: 12px;
  border-left: 4px solid #18755c;
}
.proof p,
.links,
.related {
  font-size: 14px;
}
.links {
  gap: 18px;
}
.related {
  margin: 22px 0 0;
}
.feeds {
  grid-template-columns: 1fr 1fr;
  margin-top: 10px;
}
.feeds a {
  display: block;
  border-top: 1px solid #e8eee9;
  padding: 9px 0;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
@media (max-width: 1050px) {
  .layout {
    grid-template-columns: 1fr;
  }
  .choices {
    display: flex;
    max-height: 100px;
  }
  .choices a {
    flex: 0 0 178px;
  }
}
@media (max-width: 650px) {
  .graph,
  .feeds {
    grid-template-columns: minmax(0, 1fr);
    gap: 24px;
  }
  .up,
  .down,
  .hub {
    grid-column: 1;
  }
  .hub {
    grid-row: 2;
  }
  .down {
    grid-row: 3;
  }
  .hub:before,
  .hub:after {
    content: "↓";
    left: 40%;
    top: -13px;
  }
  .hub:after {
    top: calc(100% + 11px);
  }
  .filters input {
    flex-basis: 100%;
    max-width: none;
  }
  .nodes {
    max-height: 200px;
  }
  .board {
    padding: 12px;
  }
}
</style>

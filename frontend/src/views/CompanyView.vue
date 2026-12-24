<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, errorText } from "../api";
import type { CompanyDetail } from "../types";
import { bars } from "../lib/market.mjs";
import MarketChart from "../components/MarketChart.vue";

const route = useRoute(),
  router = useRouter();
const code = computed(() => String(route.params.code || "000001"));
const result = ref<CompanyDetail>(),
  profile = computed(() => result.value?.profile);
const points = ref<ReturnType<typeof bars>>([]),
  last = computed(() => points.value.at(-1));
const search = ref(""),
  error = ref(""),
  chartError = ref(""),
  busy = ref(false),
  expanded = ref(false);
let sequence = 0,
  searchId = 0;
async function load() {
  const id = ++sequence;
  const symbol = code.value;
  busy.value = true;
  error.value = "";
  chartError.value = "";
  result.value = undefined;
  points.value = [];
  expanded.value = false;
  try {
    const record = await api.company(symbol);
    if (id !== sequence) return;
    result.value = record;
    busy.value = false;
    try {
      const data = await api.marketBars(symbol);
      if (id === sequence) points.value = bars(data.items);
    } catch (e) {
      if (id === sequence) chartError.value = errorText(e);
    }
  } catch (e) {
    if (id === sequence) error.value = errorText(e);
  } finally {
    if (id === sequence) busy.value = false;
  }
}
watch(code, load, { immediate: true });
async function suggest(
  keyword: string,
  done: (values: { value: string; code: string }[]) => void,
) {
  const id = ++searchId;
  try {
    const data = await api.marketStocks(keyword, 1);
    if (id === searchId)
      done(
        data.items.map((s) => ({
          value: s.stockCode + " · " + s.stockName,
          code: s.stockCode,
        })),
      );
  } catch (e) {
    if (id === searchId) {
      done([]);
      error.value = errorText(e);
    }
  }
}
function choose(item: Record<string, unknown>) {
  search.value = "";
  if (item.code === code.value) void load();
  else void router.push("/company/" + item.code);
}
const fields = computed(() => {
  const p = profile.value;
  if (!p) return [];
  const d = p.details;
  return [
    ["成立日期", p.founded],
    ["上市日期", p.listed],
    ["法定代表人", d.legalPerson],
    ["董事长", d.chairman],
    [
      "注册资本",
      d.capital
        ? Number(d.capital).toLocaleString("zh-CN", {
            maximumFractionDigits: 6,
          }) + (d.currency === "CNY" ? " 万元" : " 万 " + (d.currency || ""))
        : null,
    ],
    [
      "员工人数",
      d.employees ? Number(d.employees).toLocaleString("zh-CN") + " 人" : null,
    ],
    ["控股股东", d.holder],
    ["实际控制人", d.controller],
    ["联系电话", d.phone],
    ["电子邮箱", d.email],
    ["公司网站", d.website],
    ["统一社会信用代码", d.registration],
    ["注册地址", d.address],
  ];
});
function time(value?: string | null) {
  return value?.slice(0, 16).replace("T", " ") || "暂无记录";
}
</script>
<template>
  <section class="research">
    <div class="page-heading">
      <div>
        <div class="eyebrow">EQUITY RESEARCH</div>
        <h1>公司研究</h1>
      </div>
      <el-autocomplete
        v-model="search"
        clearable
        :fetch-suggestions="suggest"
        placeholder="搜索股票代码、名称或拼音"
        :highlight-first-item="true"
        @select="choose"
      />
    </div>
    <div v-if="error" class="panel">
      {{ error }} <el-button @click="load">重新加载</el-button>
    </div>
    <div v-else-if="busy" class="panel"><el-skeleton animated :rows="8" /></div>
    <template v-if="profile && result">
      <div
        v-if="result.sync && result.sync.state !== 'COMPLETED'"
        class="notice"
      >
        {{
          result.sync.state === "RUNNING"
            ? "公司档案同步中 " +
              result.sync.processed +
              " / " +
              result.sync.total
            : "最近同步未全部完成，以下为已入库资料。"
        }}
      </div>
      <article class="mast">
        <div class="title">
          <div>
            <div class="stamp">
              {{ profile.exchange }} · {{ profile.code }}　 /　
              {{ profile.details.board }}　 {{ profile.province }}
            </div>
            <h2>{{ profile.ticker }}</h2>
            <p>{{ profile.name }}</p>
            <small>{{ profile.details.englishName }}</small>
          </div>
          <div v-if="last" class="quote">
            <small>{{ last.date }} 收盘 · 元</small
            ><b>{{ last.close.toFixed(2) }}</b
            ><RouterLink :to="'/market?code=' + profile.code"
              >查看行情 ↗</RouterLink
            >
          </div>
        </div>
        <RouterLink class="finance-link" :to="'/finance/' + profile.code"
          >财务报表与同行对比 →</RouterLink
        >
        <RouterLink
          class="finance-link"
          :to="{ path: '/announcements', query: { q: profile.code } }"
          >公司公告与重大事项 →</RouterLink
        >
        <RouterLink
          class="finance-link"
          :to="{ path: '/news', query: { code: profile.code } }"
          >新闻与行业政策 →</RouterLink
        >
        <RouterLink class="finance-link" :to="'/chain/' + profile.code"
          >上下游与供应链 →</RouterLink
        >
        <div class="lead">
          <strong>主营业务</strong>
          <p>{{ profile.business }}</p>
        </div>
      </article>
      <div class="columns">
        <div>
          <article class="panel">
            <h3>公司档案</h3>
            <dl>
              <div v-for="[label, value] in fields" :key="label || ''">
                <dt>{{ label }}</dt>
                <dd>{{ value || "暂无披露" }}</dd>
              </div>
            </dl>
          </article>
          <article class="panel" :key="profile.code">
            <h3>公司简介</h3>
            <p
              class="copy"
              :class="{
                folded:
                  !expanded && (profile.details.overview?.length || 0) > 130,
              }"
            >
              {{ profile.details.overview || "暂无披露" }}
            </p>
            <button
              v-if="(profile.details.overview?.length || 0) > 130"
              class="more"
              @click="expanded = !expanded"
            >
              {{ expanded ? "收起简介 ↑" : "展开全文 ↓" }}
            </button>
            <details>
              <summary>经营范围</summary>
              <p class="copy">{{ profile.details.scope || "暂无披露" }}</p>
            </details>
          </article>
        </div>
        <aside class="industry">
          <article class="panel">
            <h3>行业归属</h3>
            <small>东方财富行业分类</small>
            <ol>
              <li
                v-for="(name, i) in [
                  profile.sector,
                  profile.industry,
                  profile.segment,
                ]"
                :key="i"
              >
                {{ name }}
              </li>
            </ol>
            <small>证监会行业分类</small>
            <p>{{ profile.csrc || "暂无披露" }}</p>
            <h4>同一细分行业</h4>
            <RouterLink
              class="peer"
              v-for="peer in result.peers"
              :key="peer.code"
              :to="'/company/' + peer.code"
              ><span>{{ peer.name }}</span
              ><span>{{ peer.code }}　↗</span></RouterLink
            >
            <small v-if="!result.peers.length">暂无其他已收录公司</small>
          </article>
        </aside>
      </div>
      <article class="panel">
        <h3>近期行情 <small>不复权 · 近 60 个交易日</small></h3>
        <MarketChart
          v-if="points.length"
          :points="points"
          :count="60"
          mode="日K"
        />
        <p v-else>{{ chartError || "暂无日线数据" }}</p>
      </article>
      <footer>
        公司资料来自
        <a
          :href="
            'https://emweb.securities.eastmoney.com/PC_HSF10/CompanySurvey/Index?type=web&code=' +
            profile.exchange +
            profile.code
          "
          target="_blank"
          rel="noopener noreferrer"
          >东方财富 F10 ↗</a
        >
        · 行情来自新浪财经<br />档案变更
        {{ time(profile.updatedAt) }}　最近同步结束
        {{ time(result.sync?.finishedAt) }}（北京时间）
      </footer>
    </template>
  </section>
</template>
<style scoped>
.finance-link {
  display: inline-block;
  color: #f0d49c;
  margin-top: 14px;
  font-size: 14px;
}
.research {
  max-width: 1400px;
  margin: auto;
  overflow-wrap: anywhere;
}
.research .page-heading {
  flex-wrap: wrap;
  gap: 14px;
}
.research :deep(.el-autocomplete) {
  width: min(320px, 100%);
  max-width: 100%;
}
.mast {
  background: #103e35;
  color: #fafdf7;
  padding: 26px 30px 22px;
  border-radius: 12px;
  border-top: 4px solid #bb9a56;
}
.title,
.lead,
.peer {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 15px;
}
.stamp,
.quote small,
.mast small {
  color: #c3dcd3;
  font-size: 13px;
}
.stamp {
  letter-spacing: 0.06em;
}
.title h2 {
  margin: 10px 0 6px;
  letter-spacing: 0.035em;
  font-size: 32px;
}
.title p {
  margin: 0 0 5px;
}
.quote {
  text-align: right;
  flex-shrink: 0;
}
.quote b {
  display: block;
  font-size: 36px;
  font-variant-numeric: tabular-nums;
  font-weight: 500;
  margin: 4px 0;
}
.quote a,
.lead strong {
  color: #f0d49c;
  font-size: 14px;
}
.lead {
  border-top: 1px solid #ffffff35;
  padding-top: 18px;
  margin-top: 20px;
  justify-content: flex-start;
  align-items: baseline;
}
.lead strong {
  white-space: nowrap;
}
.lead p,
.copy {
  margin: 0;
  line-height: 1.88;
  font-size: 15px;
  white-space: pre-line;
}
.columns {
  display: grid;
  grid-template-columns: minmax(0, 2fr) minmax(270px, 1fr);
  gap: 18px;
}
.research .panel {
  margin: 18px 0 0;
  padding: 22px 24px;
}
.research h3 {
  margin: 0 0 20px;
  font-size: 18px;
}
.research h4 {
  font-size: 15px;
  margin-top: 26px;
}
.research dl {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  margin: 0;
  column-gap: 24px;
}
dl div {
  border-top: 1px solid #e9efeb;
  padding: 12px 0;
}
dl div:last-child {
  grid-column: 1/-1;
}
dt,
.panel small,
footer {
  font-size: 13px;
  color: #62776e;
  font-weight: 400;
}
dd {
  margin: 5px 0 0;
  line-height: 1.6;
  font-size: 14px;
}
ol {
  border-left: 1px solid #96bfb1;
  margin: 14px 0 22px 6px;
  padding-left: 20px;
}
li {
  margin: 12px 0;
  padding-left: 4px;
  color: #175b49;
}
li::marker {
  content: "◆  ";
  color: #2c8867;
  font-size: 13px;
}
.peer {
  font-size: 14px;
  border-top: 1px solid #e9efeb;
  padding: 11px 0;
}
.peer:hover,
.more:hover {
  text-decoration: underline;
}
.peer span + span {
  color: #576b62;
  font-variant-numeric: tabular-nums;
}
.folded {
  display: -webkit-box;
  -webkit-line-clamp: 5;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
summary,
.more {
  color: #18795d;
  cursor: pointer;
  font-size: 14px;
}
.more {
  background: none;
  border: 0;
  padding: 8px 0;
}
details {
  margin-top: 15px;
  padding-top: 14px;
  border-top: 1px solid #e9efeb;
}
details p {
  padding-top: 10px;
}
footer {
  margin: 16px 0;
  line-height: 2;
}
.notice {
  padding: 12px;
  background: #fff4d9;
  margin-bottom: 14px;
}
@media (max-width: 1000px) {
  .columns {
    grid-template-columns: 1fr;
    gap: 0;
  }
}
@media (max-width: 600px) {
  .title,
  .lead {
    align-items: flex-start;
    flex-direction: column;
  }
  .quote {
    text-align: left;
  }
  .quote b {
    font-size: 27px;
  }
  .research dl {
    grid-template-columns: 1fr;
  }
  .research .panel,
  .mast {
    padding: 18px;
  }
}
</style>

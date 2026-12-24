<script setup lang="ts">
import { ref, onMounted } from "vue";
import { ElMessageBox, ElMessage } from "element-plus";
import { api, key, errorText } from "../api";
import { mergeMessages, researchSections } from "../lib/chatState.mjs";
import type { Conversation, Message } from "../types";
const conversations = ref<Conversation[]>([]),
  current = ref<Conversation>(),
  messages = ref<Message[]>([]),
  composer = ref(""),
  busy = ref(false),
  error = ref(""),
  page = ref(1);
let clientId = key();
async function list() {
  conversations.value = (await api.conversations()).items;
}
async function select(c: Conversation) {
  if (busy.value) return;
  error.value = "";
  try {
    current.value = await api.conversation(c.conversationId);
    page.value = Math.max(1, Math.ceil(current.value.messageCount / 100));
    messages.value = (await api.messages(c.conversationId, page.value)).items;
    composer.value = "";
    clientId = key();
  } catch (e) {
    error.value = errorText(e);
  }
}
async function create() {
  try {
    const c = await api.newConversation();
    await list();
    await select(c);
  } catch (e) {
    error.value = errorText(e);
  }
}
async function older() {
  if (!current.value || page.value <= 1) return;
  try {
    page.value--;
    messages.value = mergeMessages(
      messages.value,
      (await api.messages(current.value.conversationId, page.value)).items,
    ) as Message[];
  } catch (e) {
    error.value = errorText(e);
  }
}
async function send(text = composer.value) {
  if (!text.trim() || busy.value) return;
  if (!current.value) await create();
  if (!current.value) return;
  busy.value = true;
  error.value = "";
  try {
    const turn = await api.send(current.value.conversationId, text, clientId);
    messages.value = mergeMessages(messages.value, turn.messages) as Message[];
    current.value = turn.state;
    composer.value = "";
    clientId = key();
    await list();
  } catch (e) {
    error.value = errorText(e);
    try {
      current.value = await api.conversation(current.value.conversationId);
      messages.value = mergeMessages(
        messages.value,
        (
          await api.messages(
            current.value.conversationId,
            Math.max(1, Math.ceil(current.value.messageCount / 100)),
          )
        ).items,
      ) as Message[];
    } catch {}
  } finally {
    busy.value = false;
  }
}
async function rename(c: Conversation) {
  try {
    const { value } = await ElMessageBox.prompt("会话标题", "重命名", {
      inputValue: c.title,
      inputValidator: (v) => !!v.trim() || "标题不能为空",
    });
    await api.rename(c.conversationId, value);
    if (current.value?.conversationId === c.conversationId)
      current.value.title = value;
    await list();
  } catch (e) {
    if (e !== "cancel" && e !== "close") ElMessage.error(errorText(e));
  }
}
async function remove(c: Conversation) {
  try {
    await ElMessageBox.confirm(
      "删除会话记录？关联的分析任务仍保留。",
      "删除会话",
    );
    await api.archiveConversation(c.conversationId);
    if (current.value?.conversationId === c.conversationId) {
      current.value = undefined;
      messages.value = [];
    }
    await list();
  } catch (e) {
    if (e !== "cancel" && e !== "close") ElMessage.error(errorText(e));
  }
}
onMounted(() => list().catch((e) => (error.value = errorText(e))));
</script>
<template>
  <div>
    <div class="page-heading">
      <div>
        <div class="eyebrow">CONVERSATION / 03</div>
        <h1>智能对话</h1>
        <p>提问、补充参数或确认工具操作，保留每一轮记录。</p>
      </div>
      <el-button type="primary" :disabled="busy" @click="create"
        >＋ 新会话</el-button
      >
    </div>
    <div class="chat-layout">
      <aside class="panel conversation-list">
        <div class="section-label">会话记录</div>
        <div v-if="!conversations.length" class="muted small">
          创建你的第一个会话。
        </div>
        <div
          v-for="c in conversations"
          :key="c.conversationId"
          class="conversation-item"
          :class="{ selected: current?.conversationId === c.conversationId }"
        >
          <button class="conversation-title" @click="select(c)">
            {{ c.title
            }}<small
              >{{ new Date(c.updatedAt).toLocaleDateString() }} ·
              {{ c.messageCount }} 条</small
            >
          </button>
          <div class="conversation-actions">
            <button :disabled="busy" @click="rename(c)">重命名</button
            ><button :disabled="busy" @click="remove(c)">删除</button>
          </div>
        </div>
      </aside>
      <div class="panel chat-main">
        <div class="row-between chat-title">
          <h2>{{ current?.title || "开启一段研究对话" }}</h2>
          <el-tag v-if="current" type="info">{{ current.runtimeState }}</el-tag>
        </div>
        <el-alert
          v-if="error"
          :title="error"
          type="error"
          :closable="false"
        /><el-alert
          v-if="current && !current.canContinue && !busy"
          title="原执行上下文暂时不可继续，历史仍可阅读。请检查服务，或新建会话。"
          type="warning"
          :closable="false"
        />
        <div class="message-list">
          <el-button v-if="page > 1" text @click="older"
            >加载更早消息</el-button
          >
          <div v-if="!messages.length" class="chat-welcome">
            <div class="empty-symbol">A</div>
            <h2>从一个问题开始</h2>
            <p>试试“平安银行最新行情”，接着问“它的 2025 年报呢？”</p>
            <small
              >可查日线收盘价、财报、主营业务、公告、新闻和政策。行情按交易日更新。</small
            >
          </div>
          <article
            v-for="m in messages"
            :key="m.messageId"
            class="message"
            :class="m.role"
          >
            <div class="message-label">
              {{
                m.role === "user"
                  ? "你"
                  : m.role === "tool"
                    ? "工具"
                    : "Analyst"
              }}
              <span>{{ m.type === "text" ? "" : m.type }}</span>
            </div>
            <template
              v-for="(section, index) in researchSections(m.content, m.role)"
              :key="index"
            >
              <div class="stock-heading" v-if="section.title">
                <strong>{{ section.title }}</strong>
                <nav :aria-label="section.title + '相关资料'">
                  <RouterLink
                    v-for="link in section.links"
                    :key="link.to"
                    :to="link.to"
                    target="_blank"
                    rel="noopener"
                    :title="section.title + ' · ' + link.label"
                    >{{ link.label }} ↗</RouterLink
                  >
                </nav>
              </div>
              <p class="report-text">
                <template
                  v-for="(part, i) in section.text.split(
                    /(\/api\/v1\/announcements\/\d+\/pdf)/,
                  )"
                  :key="i"
                  ><a
                    v-if="i % 2 && m.role === 'assistant'"
                    :href="part"
                    target="_blank"
                    rel="noopener"
                    >查看原文 ↗</a
                  ><template v-else>{{ part }}</template></template
                >
              </p>
            </template>
            <div v-if="m.missingParameters.length" class="small muted">
              待补充：{{ m.missingParameters.join("、") }}
            </div>
            <div v-if="m.type === 'confirmation'" class="tag-row">
              <el-button
                size="small"
                :disabled="busy"
                @click="
                  clientId = key();
                  send('确认');
                "
                >确认</el-button
              ><el-button
                size="small"
                :disabled="busy"
                @click="
                  clientId = key();
                  send('取消');
                "
                >取消</el-button
              >
            </div>
            <RouterLink
              v-if="m.analysisId"
              :to="{ path: '/analysis', query: { id: m.analysisId } }"
              class="text-link"
              >打开关联分析 ↗</RouterLink
            >
            <div v-if="m.result" class="tool-result">
              <span class="small muted"
                >{{ m.result.tool }} · {{ m.result.status }}</span
              >
              <p>{{ m.result.summary }}</p>
            </div>
          </article>
          <div v-if="busy" class="muted small">正在处理，请勿重复发送…</div>
        </div>
        <div class="composer">
          <el-input
            v-model="composer"
            type="textarea"
            :rows="3"
            resize="none"
            maxlength="8000"
            placeholder="输入问题，或补充助手所需参数"
            :disabled="busy || (!!current && !current.canContinue)"
            @keydown.ctrl.enter.prevent="send()"
          />
          <div class="row-between">
            <span class="muted small"
              >Ctrl + Enter 发送 · 非 token 流式对话</span
            ><el-button
              type="primary"
              :loading="busy"
              :disabled="
                !composer.trim() || (!!current && !current.canContinue)
              "
              @click="send()"
              >发送</el-button
            >
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.stock-heading {
  margin: 12px 0;
  color: #153b34;
}
.stock-heading nav {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}
.stock-heading a {
  background: white;
  border: 1px solid #cee0d8;
  color: #12634e;
  border-radius: 6px;
  padding: 5px 10px;
  font-size: 13px;
  text-decoration: none;
}
.stock-heading a:hover,
.stock-heading a:focus-visible {
  background: #115846;
  color: white;
}
</style>

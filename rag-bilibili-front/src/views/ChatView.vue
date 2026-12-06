<template>
  <AppShell
    eyebrow="Streaming Chat"
    title="检索增强问答"
    subtitle="围绕当前会话持续提问。系统会结合你导入的内容逐步生成回答，你可以继续追问细节、总结观点或回顾重点。"
  >
    <template #header-actions>
      <div class="toolbar">
        <el-button @click="reloadSession" :loading="loading" :disabled="streaming">刷新会话</el-button>
        <RouterLink to="/sessions">
          <el-button>返回会话列表</el-button>
        </RouterLink>
      </div>
    </template>

    <div class="page-grid">
      <section class="surface span-8 card-section">
        <div class="card-header">
          <div>
            <div class="eyebrow">Conversation</div>
            <h2>{{ session?.videoTitle || "全部视频知识库" }}</h2>
            <p class="card-caption">
              {{
                session?.sessionType === "SINGLE_VIDEO"
                  ? "当前仅检索指定视频的字幕分片。"
                  : "当前检索当前用户全部已导入视频。"
              }}
            </p>
          </div>
          <StatusPill :label="streaming ? '生成中' : '可提问'" :tone="streaming ? 'warning' : 'success'" />
        </div>

        <el-alert
          v-if="inlineError"
          class="alert-inline"
          type="error"
          :title="inlineError"
          show-icon
          role="alert"
        />

        <div v-if="hasMoreHistory" class="toolbar history-toolbar">
          <el-button :loading="loadingHistory" :disabled="loading || streaming" @click="loadEarlierMessages">加载更早消息</el-button>
        </div>

        <div v-if="messages.length" class="message-list">
          <article v-for="message in messages" :key="message.localKey" class="surface-strong message-item">
            <div class="list-card-top">
              <StatusPill :label="roleMeta(message.role).label" :tone="roleMeta(message.role).tone" />
              <span class="muted">{{ formatDateTime(message.createTime) }}</span>
            </div>
            <MarkdownContent
              v-if="message.role === 'ASSISTANT'"
              :content="message.content || '...'"
              :sources="message.sources || []"
              class="message-content"
            />
            <p v-else class="message-content">{{ message.content || "..." }}</p>
            <MessageSources
              v-if="message.role === 'ASSISTANT'"
              :sources="message.sources || []"
            />
          </article>
        </div>

        <EmptyState
          v-else
          badge="CHAT"
          title="还没有消息"
          description="先提出一个你真正关心的问题，例如视频核心观点、实现步骤、删除规则或知识总结。"
        />

        <div class="surface-strong card-section top-gap">
          <div class="card-header">
            <div>
              <div class="eyebrow">Composer</div>
              <h3>发送问题</h3>
              <p class="card-caption">建议一次只问一个重点问题，回答会更聚焦，也更方便继续追问。</p>
            </div>
            <div class="toolbar">
              <el-button v-if="streaming" type="danger" plain @click="abortStream">停止生成</el-button>
            </div>
          </div>

          <el-form @submit.prevent="sendMessage">
            <el-form-item label="问题内容">
              <el-input
                v-model.trim="draft"
                type="textarea"
                :rows="5"
                resize="none"
                maxlength="2000"
                show-word-limit
                placeholder="例如：这个视频讲了什么？"
              />
            </el-form-item>
            <div class="toolbar">
              <el-button type="primary" :loading="streaming" :disabled="loading || loadingHistory" @click="sendMessage">开始提问</el-button>
            </div>
          </el-form>
        </div>
      </section>

      <section class="surface span-4 card-section">
        <div class="card-header">
          <div>
            <div class="eyebrow">Session Meta</div>
            <h2>会话信息</h2>
          </div>
        </div>

        <div v-if="session" class="stack">
          <div class="surface-strong card-section">
            <div class="eyebrow">使用说明</div>
            <div class="stack">
              <div><strong>问答范围：</strong>{{ session.sessionType === "SINGLE_VIDEO" ? "单个视频" : "全部视频" }}</div>
              <div><strong>视频标题：</strong>{{ session.videoTitle || "全部视频知识库" }}</div>
              <div><strong>创建时间：</strong>{{ formatDateTime(session.createTime) }}</div>
            </div>
          </div>

          <div class="surface-strong card-section">
            <div class="eyebrow">提问建议</div>
            <div class="stack top-gap">
              <div>先问“这个视频主要讲了什么”，快速了解大意。</div>
              <div>再问“有哪些关键步骤、限制或删除规则”，补齐细节。</div>
              <div>如果是全视频会话，适合做横向对比和总结归纳。</div>
              <div>回答不够聚焦时，可以换成更短、更具体的问题。</div>
            </div>
          </div>
        </div>
      </section>
    </div>
  </AppShell>
</template>

<script setup>
import { ElMessage } from "element-plus";
import { onBeforeUnmount, ref } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";

import AppShell from "../components/AppShell.vue";
import EmptyState from "../components/EmptyState.vue";
import StatusPill from "../components/StatusPill.vue";
import MarkdownContent from "../components/MarkdownContent.vue";
import MessageSources from "../components/MessageSources.vue";
import { messagesApi } from "../api/messages";
import { sessionsApi } from "../api/sessions";
import { MESSAGE_ROLE_META } from "../constants/options";
import { notifyError } from "../utils/error";
import { formatDateTime } from "../utils/format";
import { logger } from "../utils/logger";

const route = useRoute();
const router = useRouter();
const sessionId = Number(route.params.sessionId);

const session = ref(null);
const messages = ref([]);
const loading = ref(false);
const loadingHistory = ref(false);
const historyCursor = ref(null);
const hasMoreHistory = ref(false);
const streaming = ref(false);
const inlineError = ref("");
const draft = ref("");
let activeStream = null;
let historyRequestVersion = 0;
let disposed = false;

loadSession();

onBeforeUnmount(() => {
  disposed = true;
  historyRequestVersion += 1;
  abortStream();
});

function roleMeta(role) {
  return MESSAGE_ROLE_META[role] || { label: role || "UNKNOWN", tone: "warning" };
}

function withLocalKey(message) {
  return {
    localKey: message.id || `${message.role}-${Date.now()}-${Math.random().toString(16).slice(2)}`,
    ...message,
  };
}

function patchMessage(localKey, updater) {
  const index = messages.value.findIndex((item) => item.localKey === localKey);
  if (index < 0) {
    return null;
  }

  const current = messages.value[index];
  const next = typeof updater === "function" ? updater(current) : { ...current, ...updater };
  messages.value[index] = next;
  return next;
}

async function loadSession() {
  if (disposed || streaming.value || loading.value) return;
  if (!Number.isInteger(sessionId) || sessionId <= 0) {
    inlineError.value = "当前会话地址无效，已返回会话列表。";
    await router.replace({ name: "sessions" });
    return;
  }

  const version = ++historyRequestVersion;
  loading.value = true;
  loadingHistory.value = false;
  inlineError.value = "";
  try {
    const [sessionDetail, messagePage] = await Promise.all([
      sessionsApi.detail(sessionId),
      messagesApi.page(sessionId, { limit: 30 }),
    ]);
    if (disposed || version !== historyRequestVersion) return;
    session.value = sessionDetail;
    messages.value = messagePage.items.map((item) => withLocalKey(item));
    historyCursor.value = messagePage.nextCursor;
    hasMoreHistory.value = messagePage.hasMore;
  } catch (error) {
    if (disposed || version !== historyRequestVersion) return;
    inlineError.value = notifyError(error).message;
  } finally {
    if (!disposed && version === historyRequestVersion) loading.value = false;
  }
}

async function loadEarlierMessages() {
  if (disposed || streaming.value || loading.value || loadingHistory.value || !hasMoreHistory.value || !historyCursor.value) return;
  const version = ++historyRequestVersion;
  loadingHistory.value = true;
  inlineError.value = "";
  try {
    const page = await messagesApi.page(sessionId, { limit: 30, beforeId: historyCursor.value });
    if (disposed || version !== historyRequestVersion) return;
    const merged = new Map();
    [...page.items.map((item) => withLocalKey(item)), ...messages.value].forEach((message) => {
      merged.set(message.id == null ? message.localKey : String(message.id), message);
    });
    messages.value = [...merged.values()];
    historyCursor.value = page.nextCursor;
    hasMoreHistory.value = page.hasMore;
  } catch (error) {
    if (disposed || version !== historyRequestVersion) return;
    inlineError.value = notifyError(error).message;
  } finally {
    if (!disposed && version === historyRequestVersion) loadingHistory.value = false;
  }
}

async function reloadSession() {
  if (streaming.value || loading.value) return;
  await loadSession();
}

function abortStream() {
  if (!activeStream) return;
  flushPendingAssistantContent(activeStream);
  activeStream.controller.abort();
}

function clearPendingStreamFrame(stream) {
  if (!stream?.timer) return;
  clearTimeout(stream.timer);
  stream.timer = null;
}

function flushPendingAssistantContent(stream) {
  clearPendingStreamFrame(stream);
  if (!stream?.pendingDelta) return;

  patchMessage(stream.assistantKey, (current) => ({
    ...current,
    content: `${current.content || ""}${stream.pendingDelta}`,
  }));
  stream.pendingDelta = "";
}

function scheduleAssistantContent(stream, delta) {
  stream.pendingDelta += delta;
  if (stream.timer) return;

  stream.timer = setTimeout(() => {
    stream.timer = null;
    flushPendingAssistantContent(stream);
  }, 100);
}

async function sendMessage() {
  if (disposed || activeStream || loading.value || loadingHistory.value) return;
  inlineError.value = "";

  const currentDraft = draft.value.trim();
  if (!currentDraft) {
    inlineError.value = "消息内容不能为空。";
    return;
  }

  const previousDraft = draft.value;
  const userMessage = withLocalKey({
    id: null,
    role: "USER",
    content: currentDraft,
    createTime: new Date().toISOString(),
  });
  const assistantMessage = withLocalKey({
    id: null,
    role: "ASSISTANT",
    content: "",
    sources: [],
    createTime: new Date().toISOString(),
  });

  messages.value.push(userMessage, assistantMessage);
  streaming.value = true;
  const stream = {
    controller: new AbortController(),
    assistantKey: assistantMessage.localKey,
    pendingDelta: "",
    timer: null,
  };
  activeStream = stream;
  const isCurrentStream = () => !disposed && activeStream === stream && !stream.controller.signal.aborted;
  let hasStarted = false;
  let hasCompleted = false;

  try {
    await messagesApi.stream(
      sessionId,
      { content: currentDraft },
      {
        start(payload) {
          if (!isCurrentStream()) return;
          hasStarted = true;
          patchMessage(userMessage.localKey, (current) => ({
            ...current,
            id: payload.userMessageId || current.id,
          }));
          draft.value = "";
          logger.info("chat", "收到 start 事件", payload);
        },
        content(payload) {
          if (!isCurrentStream() || hasCompleted || !payload.delta) {
            return;
          }
          scheduleAssistantContent(stream, payload.delta);
        },
        end(payload) {
          if (!isCurrentStream() || hasCompleted) return;
          flushPendingAssistantContent(stream);
          hasCompleted = true;
          patchMessage(assistantMessage.localKey, (current) => ({
            ...current,
            id: payload.assistantMessageId || current.id,
            content: payload.fullContent ?? current.content,
            sources: payload.sources || current.sources || [],
          }));
          logger.info("chat", "收到 end 事件", payload);
        },
        error(payload) {
          throw new Error(payload?.message || "流式回答出现异常。");
        },
      },
      stream.controller.signal
    );
    if (stream.controller.signal.aborted) {
      throw Object.assign(new Error("已停止当前流式响应"), { name: "AbortError" });
    }
    if (!hasCompleted) {
      throw new Error("回答生成中断，未收到结束事件，请稍后刷新会话。");
    }
    if (!isCurrentStream()) return;
    ElMessage.success("回答生成完成");
  } catch (error) {
    flushPendingAssistantContent(stream);
    if (disposed || activeStream !== stream) return;
    if (stream.controller.signal.aborted || error?.name === "AbortError") {
      if (!hasStarted) {
        messages.value = messages.value.filter(
          (item) => item.localKey !== userMessage.localKey && item.localKey !== assistantMessage.localKey
        );
        draft.value = previousDraft;
      } else if (!hasCompleted) {
        patchMessage(assistantMessage.localKey, (current) => ({
          ...current,
          content: current.content || "当前回答已停止显示，你可以刷新会话后继续查看。",
        }));
      }
      ElMessage.warning("已停止当前流式响应");
    } else {
      const normalized = notifyError(error);
      inlineError.value = normalized.message;
      if (!hasStarted) {
        messages.value = messages.value.filter(
          (item) => item.localKey !== userMessage.localKey && item.localKey !== assistantMessage.localKey
        );
        draft.value = previousDraft;
      } else {
        patchMessage(assistantMessage.localKey, (current) => ({
          ...current,
          content: current.content || "回答生成中断，请稍后刷新会话再试。",
        }));
      }
    }
  } finally {
    stream.pendingDelta = "";
    clearPendingStreamFrame(stream);
    if (activeStream === stream) {
      streaming.value = false;
      activeStream = null;
    }
  }
}
</script>

<style scoped>
.history-toolbar {
  margin-bottom: 16px;
}

.message-content {
  white-space: pre-wrap;
  word-break: break-word;
}
</style>

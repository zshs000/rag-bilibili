<template>
  <AppShell
    :title="session?.videoTitle || '全部视频知识库'"
    full-height
  >
    <template #title-suffix>
      <StatusPill
        v-if="session"
        :label="session.sessionType === 'SINGLE_VIDEO' ? '单视频精读' : '全库检索'"
        :tone="session.sessionType === 'SINGLE_VIDEO' ? 'primary' : 'pink'"
      />
      <StatusPill
        v-if="streaming"
        label="流式生成中"
        tone="warning"
      />
    </template>

    <template #header-actions>
      <el-button size="small" :loading="loading" :disabled="streaming" @click="reloadSession">
        刷新对话
      </el-button>
      <RouterLink to="/sessions">
        <el-button size="small">会话管理</el-button>
      </RouterLink>
    </template>

    <div class="chat-workspace">
      <!-- Scrollable Conversation Area -->
      <div ref="streamContainerRef" class="chat-scroll-area">
        <div class="chat-column">
          <el-alert
            v-if="inlineError"
            class="alert-inline"
            type="error"
            :title="inlineError"
            show-icon
            role="alert"
          />

          <div v-if="hasMoreHistory" class="history-load-row">
            <el-button
              size="small"
              round
              :loading="loadingHistory"
              :disabled="loading || streaming"
              @click="loadEarlierMessages"
            >
              加载更早历史消息
            </el-button>
          </div>

          <!-- Messages -->
          <div v-if="messages.length" class="chat-turns">
            <div
              v-for="message in messages"
              :key="message.localKey"
              class="chat-turn"
              :class="message.role === 'USER' ? 'turn-user' : 'turn-assistant'"
            >
              <template v-if="message.role === 'USER'">
                <div class="user-bubble-wrap">
                  <div class="user-bubble">{{ message.content || "..." }}</div>
                  <span class="turn-time">{{ formatDateTime(message.createTime) }}</span>
                </div>
              </template>

              <template v-else>
                <div class="assistant-avatar" aria-hidden="true">AI</div>
                <div class="assistant-card">
                  <div class="assistant-meta">
                    <span class="assistant-name">RAG 知识助手</span>
                    <span class="turn-time">{{ formatDateTime(message.createTime) }}</span>
                  </div>

                  <div v-if="!message.content && streaming" class="typing-indicator" aria-label="正在思考">
                    <span />
                    <span />
                    <span />
                  </div>
                  <MarkdownContent
                    v-else
                    :content="message.content || '...'"
                    :sources="message.sources || []"
                  />

                  <MessageSources :sources="message.sources || []" />
                </div>
              </template>
            </div>
          </div>

          <!-- Empty Welcome State with Quick Starter Prompts -->
          <div v-else class="chat-welcome">
            <div class="welcome-badge">
              {{ session?.sessionType === "SINGLE_VIDEO" ? "单视频深度精读" : "跨视频全库综合问答" }}
            </div>
            <h2>{{ session?.videoTitle || "向你导入的全部 B 站视频提问" }}</h2>
            <p>
              {{
                session?.sessionType === "SINGLE_VIDEO"
                  ? "当前检索范围已锁定该视频，适合拆解核心观点、梳理步骤或定位具体细节。"
                  : "当前检索范围覆盖你已入库的全部视频，适合跨视频对比观点、汇总笔记。"
              }}
            </p>

            <div class="starter-grid">
              <button
                v-for="prompt in starterPrompts"
                :key="prompt.title"
                type="button"
                class="starter-chip"
                @click="useStarterPrompt(prompt.text)"
              >
                <strong>{{ prompt.title }}</strong>
                <span>{{ prompt.text }}</span>
              </button>
            </div>
          </div>
        </div>
      </div>

      <!-- Pinned Bottom Composer -->
      <div class="chat-composer-dock">
        <form class="composer-box" @submit.prevent="sendMessage">
          <textarea
            v-model="draft"
            class="composer-textarea"
            rows="2"
            maxlength="2000"
            :disabled="loading || loadingHistory"
            placeholder="输入你的问题，按 Enter 发送，Shift + Enter 换行…"
            @keydown="handleComposerKeydown"
          />

          <div class="composer-toolbar">
            <div class="composer-hints">
              <span class="char-counter">{{ draft.length }} / 2000</span>
              <span class="hint-sep">·</span>
              <span class="hint-text">回答引用标号支持点击空降 B 站原视频</span>
            </div>

            <div class="composer-actions">
              <el-button
                v-if="streaming"
                type="danger"
                size="small"
                plain
                @click="abortStream"
              >
                停止生成
              </el-button>
              <el-button
                type="primary"
                size="small"
                :loading="streaming"
                :disabled="loading || loadingHistory || !draft.trim()"
                @click="sendMessage"
              >
                发送提问
              </el-button>
            </div>
          </div>
        </form>
      </div>
    </div>
  </AppShell>
</template>

<script setup>
import { ElMessage } from "element-plus";
import { onBeforeUnmount, ref } from "vue";
import { RouterLink, useRoute, useRouter } from "vue-router";

import AppShell from "../components/AppShell.vue";
import MarkdownContent from "../components/MarkdownContent.vue";
import MessageSources from "../components/MessageSources.vue";
import StatusPill from "../components/StatusPill.vue";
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
const streamContainerRef = ref(null);
let activeStream = null;
let historyRequestVersion = 0;
let disposed = false;

const starterPrompts = [
  { title: "总结核心脉络", text: "请帮我总结主要内容、核心结论与整体脉络。" },
  { title: "提炼关键步骤", text: "这里面提到了哪些关键实现步骤、方法或操作流程？" },
  { title: "梳理避坑与限制", text: "内容中有没有强调需要注意的限制条件、常见问题或避坑建议？" },
  { title: "定位高价值片段", text: "有哪些最值得重点回看的核心观点或案例？请附上对应来源。" },
];

loadSession();

onBeforeUnmount(() => {
  disposed = true;
  historyRequestVersion += 1;
  abortStream();
});

function scrollToBottom() {
  if (!streamContainerRef.value) return;
  setTimeout(() => {
    if (streamContainerRef.value) {
      streamContainerRef.value.scrollTop = streamContainerRef.value.scrollHeight;
    }
  }, 24);
}

function useStarterPrompt(text) {
  draft.value = text;
}

function handleComposerKeydown(event) {
  if (event.key === "Enter" && !event.shiftKey && !event.isComposing) {
    event.preventDefault();
    sendMessage();
  }
}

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
    scrollToBottom();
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
  scrollToBottom();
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
  scrollToBottom();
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
          scrollToBottom();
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
.chat-workspace {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: var(--rb-bg);
}

.chat-scroll-area {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 24px 20px 16px;
}

.chat-column {
  max-width: 840px;
  margin: 0 auto;
}

.history-load-row {
  display: flex;
  justify-content: center;
  margin-bottom: 18px;
}

.chat-turns {
  display: flex;
  flex-direction: column;
  gap: 22px;
}

.chat-turn {
  display: flex;
  gap: 12px;
}

.turn-user {
  justify-content: flex-end;
}

.user-bubble-wrap {
  max-width: 78%;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 5px;
}

.user-bubble {
  padding: 11px 16px;
  border-radius: 16px 4px 16px 16px;
  background: var(--rb-blue);
  color: #ffffff;
  font-size: 14.5px;
  line-height: 1.65;
  white-space: pre-wrap;
  word-break: break-word;
  box-shadow: 0 2px 8px rgba(0, 174, 236, 0.18);
}

.turn-assistant {
  align-items: flex-start;
}

.assistant-avatar {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  display: grid;
  place-items: center;
  background: linear-gradient(135deg, var(--rb-blue) 0%, var(--rb-pink) 100%);
  color: #ffffff;
  font-size: 11.5px;
  font-weight: 800;
  flex-shrink: 0;
  margin-top: 2px;
}

.assistant-card {
  flex: 1;
  min-width: 0;
  padding: 16px 20px;
  border-radius: 4px 16px 16px 16px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border);
  box-shadow: var(--rb-shadow-xs);
}

.assistant-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}

.assistant-name {
  font-size: 12.5px;
  font-weight: 700;
  color: var(--rb-text);
}

.turn-time {
  font-size: 11.5px;
  color: var(--rb-text-muted);
}

/* Typing Dots */
.typing-indicator {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 2px;
}

.typing-indicator span {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--rb-blue);
  animation: pulseDot 1.2s infinite ease-in-out;
}

.typing-indicator span:nth-child(2) {
  animation-delay: 0.2s;
}

.typing-indicator span:nth-child(3) {
  animation-delay: 0.4s;
}

@keyframes pulseDot {
  0%, 80%, 100% { opacity: 0.28; transform: scale(0.85); }
  40% { opacity: 1; transform: scale(1.1); }
}

/* Welcome Empty State */
.chat-welcome {
  padding: 44px 16px 24px;
  text-align: center;
}

.welcome-badge {
  display: inline-block;
  padding: 4px 12px;
  border-radius: 999px;
  background: var(--rb-blue-soft);
  color: var(--rb-blue);
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 14px;
}

.chat-welcome h2 {
  margin: 0 0 10px;
  font-size: 22px;
  font-weight: 750;
  color: var(--rb-text);
}

.chat-welcome p {
  max-width: 560px;
  margin: 0 auto 28px;
  font-size: 13.5px;
  line-height: 1.68;
  color: var(--rb-text-secondary);
}

.starter-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  text-align: left;
}

.starter-chip {
  padding: 13px 15px;
  border-radius: 11px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border);
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 4px;
  transition: border-color 0.16s ease, box-shadow 0.16s ease, transform 0.16s ease;
}

.starter-chip:hover {
  border-color: var(--rb-blue);
  box-shadow: var(--rb-shadow-xs);
  transform: translateY(-1px);
}

.starter-chip strong {
  font-size: 13px;
  font-weight: 600;
  color: var(--rb-text);
}

.starter-chip span {
  font-size: 12px;
  color: var(--rb-text-secondary);
  line-height: 1.45;
}

/* Composer Dock */
.chat-composer-dock {
  padding: 10px 20px 18px;
  background: linear-gradient(180deg, transparent 0%, var(--rb-bg) 28%);
}

.composer-box {
  max-width: 840px;
  margin: 0 auto;
  padding: 12px 14px 10px;
  border-radius: 14px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border);
  box-shadow: var(--rb-shadow-sm);
  transition: border-color 0.18s ease, box-shadow 0.18s ease;
}

.composer-box:focus-within {
  border-color: var(--rb-blue);
  box-shadow: 0 0 0 3px var(--rb-blue-soft), var(--rb-shadow-sm);
}

.composer-textarea {
  width: 100%;
  min-height: 46px;
  max-height: 160px;
  border: none;
  outline: none;
  resize: vertical;
  background: transparent;
  color: var(--rb-text);
  font-size: 14px;
  line-height: 1.6;
}

.composer-textarea::placeholder {
  color: var(--rb-text-muted);
}

.composer-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 6px;
  padding-top: 8px;
  border-top: 1px solid var(--rb-border-soft);
}

.composer-hints {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--rb-text-muted);
}

.char-counter {
  font-family: var(--rb-font-mono);
}

.composer-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

@media (max-width: 720px) {
  .starter-grid {
    grid-template-columns: 1fr;
  }

  .user-bubble-wrap {
    max-width: 90%;
  }

  .hint-sep,
  .hint-text {
    display: none;
  }
}
</style>

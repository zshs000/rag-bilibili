<template>
  <AppShell
    title="全部会话"
    subtitle="管理单视频精读与全库综合问答记录，也可直接在左侧边栏秒切最近会话"
  >
    <template #header-actions>
      <el-button type="primary" @click="openCreateDialog()">+ 新建会话</el-button>
    </template>

    <!-- Filter & Overview Strip -->
    <section class="sessions-subbar surface">
      <div class="scope-stats">
        <div class="scope-stat">
          <span>已加载</span>
          <strong>{{ sessions.length }}</strong>
        </div>
        <span class="stat-sep" />
        <div class="scope-stat">
          <span class="dot single" />
          <span>单视频精读</span>
          <strong>{{ singleCount }}</strong>
        </div>
        <span class="stat-sep" />
        <div class="scope-stat">
          <span class="dot all" />
          <span>全库综合</span>
          <strong>{{ allVideosCount }}</strong>
        </div>
      </div>

      <div class="filter-actions">
        <el-input
          v-model.trim="keyword"
          placeholder="搜索会话关联标题…"
          maxlength="100"
          clearable
          class="session-search"
        />
        <el-button :loading="loading" @click="loadData()">刷新</el-button>
      </div>
    </section>

    <el-alert
      v-if="inlineError"
      class="alert-inline top-gap"
      type="error"
      :title="inlineError"
      show-icon
    />

    <!-- Session Grid -->
    <div v-if="sessions.length" class="session-card-grid top-gap">
      <article
        v-for="session in sessions"
        :key="session.id"
        class="session-card surface"
        @click="openChat(session.id)"
      >
        <div class="session-card-top">
          <StatusPill
            :label="session.sessionType === 'SINGLE_VIDEO' ? '单视频精读' : '全库综合检索'"
            :tone="session.sessionType === 'SINGLE_VIDEO' ? 'primary' : 'pink'"
          />
          <span class="session-time">{{ formatDateTime(session.createTime) }}</span>
        </div>

        <h3 class="session-title">
          {{ session.videoTitle || "全部视频知识库" }}
        </h3>

        <p class="session-desc">
          {{
            session.sessionType === "SINGLE_VIDEO"
              ? "仅在该视频的字幕向量分片内精准检索与溯源。"
              : "跨当前账号已导入的全部视频进行综合归纳与横向对比。"
          }}
        </p>

        <div class="session-card-bottom" @click.stop>
          <el-button type="primary" size="small" @click="openChat(session.id)">
            进入对话
          </el-button>
          <el-button type="danger" size="small" plain @click="removeSession(session)">
            删除
          </el-button>
        </div>
      </article>
    </div>

    <div v-else class="top-gap">
      <EmptyState
        badge="SESSIONS"
        title="暂无匹配的问答会话"
        :description="keyword ? '当前筛选关键词下没有匹配的会话记录。' : '创建一个“单视频精读”或“全库综合”会话，立即开始提问。'"
      >
        <el-button type="primary" @click="openCreateDialog()">立即创建会话</el-button>
      </EmptyState>
    </div>

    <div v-if="hasMore" class="load-more-row top-gap">
      <el-button :loading="loading" @click="loadData(true)">加载更多会话</el-button>
    </div>

    <SessionDialog
      v-model="dialogVisible"
      :loading="creating"
      :preset-video-id="presetVideoId"
      @submit="handleCreateSession"
    />
  </AppShell>
</template>

<script setup>
import { ElMessage, ElMessageBox } from "element-plus";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { useRouter } from "vue-router";
import AppShell from "../components/AppShell.vue";
import EmptyState from "../components/EmptyState.vue";
import SessionDialog from "../components/SessionDialog.vue";
import StatusPill from "../components/StatusPill.vue";
import { sessionsApi } from "../api/sessions";
import { notifyError } from "../utils/error";
import { formatDateTime } from "../utils/format";

const router = useRouter();

const sessions = ref([]);
const loading = ref(false);
const creating = ref(false);
const inlineError = ref("");
const dialogVisible = ref(false);
const presetVideoId = ref(null);
const keyword = ref("");

const hasMore = ref(false);
const nextCursor = ref(null);
let requestVersion = 0;
let searchTimer;

watch(keyword, () => {
  requestVersion += 1;
  sessions.value = [];
  nextCursor.value = null;
  hasMore.value = false;
  loading.value = true;
  clearTimeout(searchTimer);
  searchTimer = setTimeout(() => loadData(), 300);
});

onBeforeUnmount(() => {
  requestVersion += 1;
  clearTimeout(searchTimer);
});

const singleCount = computed(() => sessions.value.filter((item) => item.sessionType === "SINGLE_VIDEO").length);
const allVideosCount = computed(() => sessions.value.filter((item) => item.sessionType === "ALL_VIDEOS").length);

loadData();

async function loadData(append = false) {
  if (append && (loading.value || !hasMore.value)) return;
  clearTimeout(searchTimer);
  const version = ++requestVersion;
  loading.value = true;
  inlineError.value = "";
  try {
    const page = await sessionsApi.page({
      limit: 30,
      q: keyword.value || undefined,
      beforeId: append ? nextCursor.value : undefined,
    });
    if (version !== requestVersion) return;
    const loadedIds = new Set(append ? sessions.value.map((session) => session.id) : []);
    sessions.value = append
      ? [...sessions.value, ...page.items.filter((session) => !loadedIds.has(session.id))]
      : page.items;
    hasMore.value = page.hasMore;
    nextCursor.value = page.nextCursor;
  } catch (error) {
    if (version === requestVersion) inlineError.value = notifyError(error).message;
  } finally {
    if (version === requestVersion) loading.value = false;
  }
}

function openCreateDialog(videoId = null) {
  presetVideoId.value = videoId;
  dialogVisible.value = true;
}

async function handleCreateSession(payload) {
  creating.value = true;
  try {
    const session = await sessionsApi.create(payload);
    ElMessage.success("会话创建成功");
    dialogVisible.value = false;
    await loadData();
    await router.push({ name: "chat", params: { sessionId: session.id } });
  } catch (error) {
    notifyError(error);
  } finally {
    creating.value = false;
  }
}

async function removeSession(session) {
  try {
    await ElMessageBox.confirm("确定删除这个会话吗？历史对话记录将被一并移除。", "删除会话", {
      confirmButtonText: "确认删除",
      cancelButtonText: "取消",
      type: "warning",
    });
    await sessionsApi.remove(session.id);
    ElMessage.success("会话已删除");
    await loadData();
  } catch (error) {
    if (error !== "cancel") {
      notifyError(error);
    }
  }
}

async function openChat(sessionId) {
  await router.push({ name: "chat", params: { sessionId } });
}
</script>

<style scoped>
.sessions-subbar {
  padding: 14px 18px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.scope-stats {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}

.scope-stat {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--rb-text-secondary);
}

.scope-stat strong {
  font-size: 17px;
  font-weight: 750;
  color: var(--rb-text);
}

.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
}
.dot.single { background: var(--rb-blue); }
.dot.all { background: var(--rb-pink); }

.stat-sep {
  width: 1px;
  height: 18px;
  background: var(--rb-border);
}

.filter-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.session-search {
  width: 240px;
}

.session-card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(320px, 1fr));
  gap: 16px;
}

.session-card {
  padding: 18px;
  display: flex;
  flex-direction: column;
  gap: 10px;
  cursor: pointer;
  transition: border-color 0.16s ease, box-shadow 0.16s ease, transform 0.16s ease;
}

.session-card:hover {
  border-color: var(--rb-blue-border);
  box-shadow: var(--rb-shadow-sm);
  transform: translateY(-2px);
}

.session-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.session-time {
  font-size: 12px;
  color: var(--rb-text-muted);
}

.session-title {
  margin: 2px 0 0;
  font-size: 15.5px;
  font-weight: 650;
  color: var(--rb-text);
  line-height: 1.45;
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.session-desc {
  margin: 0;
  flex: 1;
  font-size: 13px;
  color: var(--rb-text-secondary);
  line-height: 1.55;
}

.session-card-bottom {
  margin-top: 4px;
  padding-top: 12px;
  border-top: 1px solid var(--rb-border-soft);
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.load-more-row {
  display: flex;
  justify-content: center;
}

@media (max-width: 640px) {
  .session-search,
  .filter-actions {
    width: 100%;
  }
  .session-card-grid {
    grid-template-columns: 1fr;
  }
}
</style>

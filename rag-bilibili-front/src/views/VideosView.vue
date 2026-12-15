<template>
  <AppShell
    title="视频资料库"
    subtitle="管理已入库的 B 站视频字幕切片，随时围绕单支视频或整个资料库发起提问"
  >
    <template #header-actions>
      <el-button size="default" @click="createAllVideosSession">全库综合问答</el-button>
      <RouterLink to="/import">
        <el-button type="primary" size="default">+ 导入视频</el-button>
      </RouterLink>
    </template>

    <!-- Compact Filter & Stats Bar -->
    <section class="library-Subbar surface">
      <div class="kpi-strip">
        <div class="kpi-item">
          <span class="kpi-label">当前加载</span>
          <strong class="kpi-value">{{ videos.length }}</strong>
        </div>
        <span class="kpi-divider" />
        <div class="kpi-item">
          <span class="kpi-label">可直接问答</span>
          <strong class="kpi-value success">{{ readyCount }}</strong>
        </div>
        <span class="kpi-divider" />
        <div class="kpi-item">
          <span class="kpi-label">导入异常</span>
          <strong class="kpi-value" :class="{ danger: failedCount > 0 }">{{ failedCount }}</strong>
        </div>
      </div>

      <div class="filter-controls">
        <el-input
          v-model.trim="keyword"
          placeholder="搜索视频标题或 BV 号…"
          maxlength="100"
          clearable
          class="search-input"
        />
        <el-button :loading="loading" @click="loadVideos()">刷新</el-button>
      </div>
    </section>

    <el-alert
      v-if="inlineError"
      class="alert-inline top-gap"
      type="error"
      :title="inlineError"
      show-icon
    />

    <!-- Video Media Grid -->
    <div v-if="videos.length" class="video-card-grid top-gap">
      <article v-for="video in videos" :key="video.id" class="video-media-card surface">
        <div class="media-card-banner">
          <a
            class="bvid-pill code-text"
            :href="`https://www.bilibili.com/video/${video.bvid}`"
            target="_blank"
            rel="noopener noreferrer"
            title="在 B 站打开原视频"
          >
            <svg width="12" height="12" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true">
              <polygon points="4,3 13,8 4,13" />
            </svg>
            {{ video.bvid }}
          </a>
          <StatusPill :label="statusMeta(video.status).label" :tone="statusMeta(video.status).tone" />
        </div>

        <div class="media-card-body">
          <h3 class="media-title" :title="video.title">{{ video.title }}</h3>
          <p class="media-desc">{{ clampText(video.description, 110) || "暂无视频简介" }}</p>

          <el-alert
            v-if="video.status === 'FAILED' && video.failReason"
            class="fail-alert"
            type="warning"
            :closable="false"
            :title="video.failReason"
            show-icon
          />
        </div>

        <div class="media-card-footer">
          <div class="media-meta">
            <span><strong>{{ video.chunkCount ?? "--" }}</strong> 个语义切片</span>
            <span>·</span>
            <span>{{ formatDateTime(video.importTime) }}</span>
          </div>

          <div class="media-actions">
            <el-button
              type="primary"
              size="small"
              :disabled="video.status !== 'SUCCESS'"
              @click="createSingleSession(video)"
            >
              开始问答
            </el-button>
            <el-button size="small" @click="showVideoDetail(video.id)">详情</el-button>
            <el-button type="danger" size="small" plain @click="deleteVideo(video)">删除</el-button>
          </div>
        </div>
      </article>
    </div>

    <div v-else class="top-gap">
      <EmptyState
        badge="VIDEO LIBRARY"
        :title="keyword ? '没有找到匹配的视频' : '知识库还没有视频资料'"
        :description="keyword ? '请尝试更换标题关键词或 BV 号重新搜索。' : '导入第一支 B 站视频后，系统会自动提取字幕并构建可溯源向量索引。'"
      >
        <RouterLink to="/import">
          <el-button type="primary">去导入视频</el-button>
        </RouterLink>
      </EmptyState>
    </div>

    <div v-if="hasMore" class="load-more-row top-gap">
      <el-button :loading="loading" @click="loadVideos(true)">加载更多视频</el-button>
    </div>

    <!-- Detail Drawer -->
    <el-drawer v-model="detailVisible" title="视频资料详情" size="460px">
      <div v-loading="detailLoading" class="stack">
        <template v-if="selectedVideo">
          <div class="drawer-section rb-subcard">
            <div class="drawer-head-tags">
              <span class="badge-inline code-text">{{ selectedVideo.bvid }}</span>
              <StatusPill :label="statusMeta(selectedVideo.status).label" :tone="statusMeta(selectedVideo.status).tone" />
            </div>
            <h3 class="drawer-video-title">{{ selectedVideo.title }}</h3>
            <p class="card-caption">{{ selectedVideo.description || "暂无视频简介" }}</p>
          </div>

          <div class="drawer-section rb-subcard">
            <div class="detail-kv-list">
              <div class="kv-row">
                <span>BV 编号</span>
                <a
                  class="bili-ext-link code-text"
                  :href="`https://www.bilibili.com/video/${selectedVideo.bvid}`"
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  {{ selectedVideo.bvid }} ↗
                </a>
              </div>
              <div class="kv-row">
                <span>索引状态</span>
                <strong>{{ statusMeta(selectedVideo.status).label }}</strong>
              </div>
              <div class="kv-row">
                <span>字幕切片数</span>
                <strong>{{ selectedVideo.chunkCount ?? "--" }}</strong>
              </div>
              <div class="kv-row">
                <span>导入时间</span>
                <span>{{ formatDateTime(selectedVideo.importTime) }}</span>
              </div>
              <div v-if="selectedVideo.failReason" class="kv-row fail">
                <span>失败原因</span>
                <span>{{ selectedVideo.failReason }}</span>
              </div>
            </div>
          </div>

          <div class="toolbar">
            <el-button
              type="primary"
              class="full-width"
              :disabled="selectedVideo.status !== 'SUCCESS'"
              @click="createSingleSession(selectedVideo)"
            >
              围绕该视频创建 AI 对话
            </el-button>
          </div>
        </template>
      </div>
    </el-drawer>
  </AppShell>
</template>

<script setup>
import { ElMessage, ElMessageBox } from "element-plus";
import { computed, onBeforeUnmount, ref, watch } from "vue";
import { RouterLink, useRouter } from "vue-router";
import AppShell from "../components/AppShell.vue";
import EmptyState from "../components/EmptyState.vue";
import StatusPill from "../components/StatusPill.vue";
import { sessionsApi } from "../api/sessions";
import { videosApi } from "../api/videos";
import { VIDEO_STATUS_META } from "../constants/options";
import { notifyError } from "../utils/error";
import { clampText, formatDateTime } from "../utils/format";

const router = useRouter();

const videos = ref([]);
const loading = ref(false);
const inlineError = ref("");
const keyword = ref("");
const detailVisible = ref(false);
const detailLoading = ref(false);
const selectedVideo = ref(null);

const hasMore = ref(false);
const nextCursor = ref(null);
let requestVersion = 0;
let searchTimer;

watch(keyword, () => {
  requestVersion += 1;
  videos.value = [];
  nextCursor.value = null;
  hasMore.value = false;
  loading.value = true;
  clearTimeout(searchTimer);
  searchTimer = setTimeout(() => loadVideos(), 300);
});

onBeforeUnmount(() => {
  requestVersion += 1;
  clearTimeout(searchTimer);
});

const readyCount = computed(() => videos.value.filter((item) => item.status === "SUCCESS").length);
const failedCount = computed(() => videos.value.filter((item) => item.status === "FAILED").length);

loadVideos();

function statusMeta(status) {
  return VIDEO_STATUS_META[status] || { label: status || "--", tone: "warning" };
}

async function loadVideos(append = false) {
  if (append && (loading.value || !hasMore.value)) return;
  clearTimeout(searchTimer);
  const version = ++requestVersion;
  loading.value = true;
  inlineError.value = "";
  try {
    const page = await videosApi.page({
      limit: 30,
      q: keyword.value || undefined,
      beforeId: append ? nextCursor.value : undefined,
    });
    if (version !== requestVersion) return;
    const loadedIds = new Set(append ? videos.value.map((video) => video.id) : []);
    videos.value = append
      ? [...videos.value, ...page.items.filter((video) => !loadedIds.has(video.id))]
      : page.items;
    hasMore.value = page.hasMore;
    nextCursor.value = page.nextCursor;
  } catch (error) {
    if (version === requestVersion) inlineError.value = notifyError(error).message;
  } finally {
    if (version === requestVersion) loading.value = false;
  }
}

async function showVideoDetail(id) {
  detailVisible.value = true;
  detailLoading.value = true;
  try {
    selectedVideo.value = await videosApi.detail(id);
  } catch (error) {
    detailVisible.value = false;
    notifyError(error);
  } finally {
    detailLoading.value = false;
  }
}

async function createSingleSession(video) {
  try {
    const session = await sessionsApi.create({
      sessionType: "SINGLE_VIDEO",
      videoId: video.id,
    });
    detailVisible.value = false;
    ElMessage.success("会话创建成功");
    await router.push({ name: "chat", params: { sessionId: session.id } });
  } catch (error) {
    notifyError(error);
  }
}

async function createAllVideosSession() {
  try {
    const session = await sessionsApi.create({
      sessionType: "ALL_VIDEOS",
      videoId: null,
    });
    ElMessage.success("全库会话已创建");
    await router.push({ name: "chat", params: { sessionId: session.id } });
  } catch (error) {
    notifyError(error);
  }
}

async function deleteVideo(video) {
  try {
    await ElMessageBox.confirm(
      `确定删除《${video.title}》吗？该操作会联动删除向量数据和相关单视频会话。`,
      "删除视频",
      {
        confirmButtonText: "确认删除",
        cancelButtonText: "取消",
        type: "warning",
      }
    );
    await videosApi.remove(video.id);
    ElMessage.success("视频已删除");
    await loadVideos();
  } catch (error) {
    if (error !== "cancel") {
      notifyError(error);
    }
  }
}
</script>

<style scoped>
.library-Subbar {
  padding: 14px 18px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.kpi-strip {
  display: flex;
  align-items: center;
  gap: 18px;
  flex-wrap: wrap;
}

.kpi-item {
  display: flex;
  align-items: baseline;
  gap: 7px;
}

.kpi-label {
  font-size: 12.5px;
  color: var(--rb-text-secondary);
}

.kpi-value {
  font-size: 18px;
  font-weight: 750;
  color: var(--rb-text);
}

.kpi-value.success {
  color: var(--rb-success);
}

.kpi-value.danger {
  color: var(--rb-danger);
}

.kpi-divider {
  width: 1px;
  height: 18px;
  background: var(--rb-border);
}

.filter-controls {
  display: flex;
  align-items: center;
  gap: 8px;
}

.search-input {
  width: 260px;
}

/* Video Card Grid */
.video-card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(330px, 1fr));
  gap: 16px;
}

.video-media-card {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  transition: border-color 0.18s ease, box-shadow 0.18s ease, transform 0.18s ease;
}

.video-media-card:hover {
  border-color: var(--rb-blue-border);
  box-shadow: var(--rb-shadow-sm);
  transform: translateY(-2px);
}

.media-card-banner {
  padding: 12px 16px;
  background: linear-gradient(90deg, var(--rb-blue-soft) 0%, transparent 100%);
  border-bottom: 1px solid var(--rb-border-soft);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.bvid-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  font-weight: 600;
  color: var(--rb-blue);
}

.bvid-pill:hover {
  text-decoration: underline;
}

.media-card-body {
  flex: 1;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.media-title {
  margin: 0;
  font-size: 15.5px;
  font-weight: 650;
  line-height: 1.45;
  color: var(--rb-text);
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.media-desc {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--rb-text-secondary);
  display: -webkit-box;
  overflow: hidden;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.fail-alert {
  margin-top: 6px;
}

.media-card-footer {
  padding: 12px 16px 14px;
  border-top: 1px solid var(--rb-border-soft);
  background: var(--rb-surface-muted);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.media-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--rb-text-muted);
}

.media-meta strong {
  color: var(--rb-text);
  font-family: var(--rb-font-mono);
}

.media-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.load-more-row {
  display: flex;
  justify-content: center;
}

/* Drawer */
.drawer-section {
  padding: 16px;
}

.drawer-head-tags {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}

.drawer-video-title {
  margin: 0 0 8px;
  font-size: 16px;
  font-weight: 700;
  line-height: 1.45;
  color: var(--rb-text);
}

.detail-kv-list {
  display: grid;
  gap: 10px;
}

.kv-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  font-size: 13px;
  color: var(--rb-text-secondary);
}

.kv-row strong {
  color: var(--rb-text);
}

.kv-row.fail {
  color: var(--rb-danger);
}

.bili-ext-link {
  color: var(--rb-blue);
  font-weight: 600;
}

@media (max-width: 640px) {
  .search-input {
    width: 100%;
  }
  .filter-controls {
    width: 100%;
  }
  .video-card-grid {
    grid-template-columns: 1fr;
  }
}
</style>

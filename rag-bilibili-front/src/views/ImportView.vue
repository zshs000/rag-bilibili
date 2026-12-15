<template>
  <AppShell
    title="视频导入中心"
    subtitle="支持单链接快速入库、50 条并发批量任务，以及直接从 B 站收藏夹与 UP 主投稿勾选"
  >
    <template #header-actions>
      <RouterLink to="/videos">
        <el-button size="default">查看视频资料库</el-button>
      </RouterLink>
    </template>

    <!-- Mode Switcher Bar -->
    <div class="import-mode-bar surface">
      <button
        type="button"
        class="mode-tab-btn"
        :class="{ active: mode === 'single' }"
        @click="mode = 'single'"
      >
        <span class="mode-num">01</span>
        <span>单视频快速导入</span>
      </button>
      <button
        type="button"
        class="mode-tab-btn"
        :class="{ active: mode === 'batch' }"
        @click="mode = 'batch'"
      >
        <span class="mode-num">02</span>
        <span>多行批量导入</span>
      </button>
      <button
        type="button"
        class="mode-tab-btn"
        :class="{ active: mode === 'source' }"
        @click="mode = 'source'"
      >
        <span class="mode-num">03</span>
        <span>从 B 站收藏夹 / UP 主选择</span>
      </button>
    </div>

    <!-- Single Video Mode -->
    <div v-show="mode === 'single'" class="import-single-grid top-gap">
      <section class="surface card-section">
        <div class="card-header">
          <div>
            <h2>单支视频入库</h2>
            <p class="card-caption">输入 BV 号或完整的 Bilibili 视频链接，自动拉取字幕并完成向量切片。</p>
          </div>
          <StatusPill
            :label="taskState.submitting ? '创建中' : taskState.batch ? taskMeta.label : '就绪'"
            :tone="taskState.batch ? taskMeta.tone : 'primary'"
          />
        </div>

        <el-alert
          v-if="inlineError"
          class="alert-inline"
          type="error"
          :title="inlineError"
          show-icon
          role="alert"
        />

        <el-form label-position="top" @submit.prevent="handleSubmit">
          <el-form-item label="目标视频（BV 号或 B 站视频 URL）">
            <el-input
              v-model.trim="form.bvidOrUrl"
              size="large"
              placeholder="例如 BV1DCfsBKExV 或 https://www.bilibili.com/video/BV1DCfsBKExV"
            />
          </el-form-item>

          <div class="credential-panel rb-subcard">
            <div class="credential-panel-head">
              <div>
                <strong>B 站访问凭证（Cookie 字段）</strong>
                <p>凭证不写入浏览器存储；后台加密暂存 30 分钟，批次成功后立即清除。到期后重试需重新填写凭证。</p>
              </div>
              <el-button size="small" text @click="clearCredentials">清空凭证</el-button>
            </div>

            <div class="credential-fields-grid">
              <el-form-item label="SESSDATA">
                <el-input v-model.trim="form.sessdata" type="password" show-password placeholder="粘贴 SESSDATA" />
              </el-form-item>
              <el-form-item label="bili_jct">
                <el-input v-model.trim="form.biliJct" type="password" show-password placeholder="粘贴 bili_jct" />
              </el-form-item>
              <el-form-item label="buvid3">
                <el-input v-model.trim="form.buvid3" type="password" show-password placeholder="粘贴 buvid3" />
              </el-form-item>
            </div>
          </div>

          <div class="submit-toolbar top-gap">
            <el-button
              type="primary"
              size="large"
              :loading="taskState.submitting"
              :disabled="taskRunning"
              @click="handleSubmit"
            >
              开始导入视频
            </el-button>
          </div>
        </el-form>
      </section>

      <aside class="surface card-section status-sidebar">
        <div class="card-header">
          <div>
            <h2>任务实时进度</h2>
            <p class="card-caption">{{ requestState }}</p>
          </div>
        </div>

        <div v-if="taskState.batch" class="task-live-card rb-subcard">
          <div class="task-live-head">
            <strong>导入批次 #{{ taskState.batch.id }}</strong>
            <StatusPill :label="taskMeta.label" :tone="taskMeta.tone" />
          </div>

          <div class="task-target-bvid code-text">
            {{ taskItem?.bvid || taskItem?.originalInput }}
          </div>

          <el-alert
            v-if="taskItem?.failReason"
            class="top-gap"
            type="error"
            :closable="false"
            :title="taskItem.failReason"
            show-icon
          />

          <div class="task-time-note">
            创建时间：{{ formatDateTime(taskState.batch.createTime) }}
          </div>

          <div class="toolbar top-gap">
            <el-button v-if="taskRunning && taskState.polling" size="small" @click="stopPolling">
              暂停轮询
            </el-button>
            <el-button
              v-if="taskRunning"
              size="small"
              :loading="taskState.refreshing"
              @click="refreshTask"
            >
              {{ taskState.polling ? "立即刷新" : "恢复进度轮询" }}
            </el-button>
            <el-button size="small" @click="showTaskHistory">批次记录</el-button>
            <RouterLink to="/videos">
              <el-button type="primary" size="small" plain>前往视频库</el-button>
            </RouterLink>
          </div>
        </div>

        <div class="guide-steps rb-subcard">
          <strong>如何获取 B 站三项凭证？</strong>
          <ol>
            <li>在电脑浏览器登录 <code>bilibili.com</code> 并按 <code>F12</code> 打开开发者工具。</li>
            <li>切换到 <code>Application（应用）</code> → <code>Cookies</code>。</li>
            <li>依次复制 <code>SESSDATA</code>、<code>bili_jct</code>、<code>buvid3</code> 填入左侧即可。</li>
          </ol>
        </div>
      </aside>
    </div>

    <!-- Batch Import Mode -->
    <div v-show="mode === 'batch'" class="top-gap">
      <BatchImportPanel ref="batchPanel" />
    </div>

    <!-- Bilibili Source Browser Mode -->
    <div v-show="mode === 'source'" class="top-gap">
      <BilibiliSourceBrowser />
    </div>
  </AppShell>
</template>

<script setup>
import { ElMessage } from "element-plus";
import { computed, nextTick, onBeforeUnmount, reactive, ref } from "vue";
import { RouterLink } from "vue-router";
import AppShell from "../components/AppShell.vue";
import BatchImportPanel from "../components/BatchImportPanel.vue";
import BilibiliSourceBrowser from "../components/BilibiliSourceBrowser.vue";
import StatusPill from "../components/StatusPill.vue";
import { videoImportBatchesApi } from "../api/video-import-batches";
import { formatDateTime } from "../utils/format";
import { notifyError } from "../utils/error";
import { createSingleVideoImportTask } from "../utils/single-video-import-task";

const STORAGE_KEY = "rag-bilibili-credentials";
const mode = ref("single");
const batchPanel = ref(null);

const inlineError = ref("");
const taskState = ref({ batch: null, submitting: false, polling: false, refreshing: false });
const taskRunning = computed(() => taskState.value.batch?.status === "RUNNING");
const taskItem = computed(() => taskState.value.batch?.items?.[0] || null);
const taskMeta = computed(() => ({
  QUEUED: { label: "排队中", tone: "info" },
  RUNNING: { label: "导入中", tone: "warning" },
  SUCCEEDED: { label: "导入成功", tone: "success" },
  SKIPPED: { label: "已跳过", tone: "info" },
  FAILED: { label: "导入失败", tone: "danger" },
}[taskItem.value?.status] || { label: "等待进度", tone: "info" }));
const requestState = computed(() => {
  if (taskState.value.submitting) return "正在创建导入任务。";
  if (!taskState.value.batch) return inlineError.value ? "任务尚未创建，请检查输入或稍后重试。" : "提交任务后，后台队列将自动完成字幕提取与向量切片。";
  if (taskState.value.refreshing) return "正在更新任务进度。";
  if (taskRunning.value && inlineError.value) return "进度获取失败，后台任务继续执行，可重新刷新进度。";
  if (taskRunning.value && !taskState.value.polling) return "已停止刷新进度，后台任务继续执行。";
  return {
    QUEUED: "任务已创建，等待后台处理。",
    RUNNING: "正在导入视频，进度会自动更新。",
    SUCCEEDED: "导入完成，可以去视频列表开始问答。",
    SKIPPED: "视频已导入或已有导入任务，本次已跳过。",
    FAILED: "导入失败，可查看失败原因或在批量导入历史中重试。",
  }[taskItem.value?.status] || "正在获取任务进度。";
});
const form = reactive({
  bvidOrUrl: "",
  sessdata: "",
  biliJct: "",
  buvid3: "",
});

sessionStorage.removeItem(STORAGE_KEY);
const importTask = createSingleVideoImportTask({
  api: videoImportBatchesApi,
  onChange(state) { taskState.value = state; },
  onError(error) { inlineError.value = notifyError(error).message; },
});
onBeforeUnmount(() => importTask.dispose());

function stopPolling() {
  importTask.stop();
}

async function showTaskHistory() {
  const batchId = taskState.value.batch?.id;
  if (!batchId) return;
  mode.value = "batch";
  await nextTick();
  await batchPanel.value?.openBatch(batchId);
}

async function refreshTask() {
  inlineError.value = "";
  await importTask.refresh();
}

function clearCredentials() {
  form.sessdata = "";
  form.biliJct = "";
  form.buvid3 = "";
  sessionStorage.removeItem(STORAGE_KEY);
  ElMessage.success("凭证已清除");
}

async function handleSubmit() {
  if (taskState.value.submitting || taskRunning.value) return;
  inlineError.value = "";

  if (!form.bvidOrUrl || !form.sessdata || !form.biliJct || !form.buvid3) {
    inlineError.value = "请完整填写 BV/URL 与 3 个凭证字段。";
    return;
  }

  const batch = await importTask.submit(form);
  if (batch) ElMessage.success("导入任务已创建");
}
</script>

<style scoped>
.import-mode-bar {
  padding: 6px;
  display: inline-flex;
  flex-wrap: wrap;
  gap: 6px;
}

.mode-tab-btn {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 36px;
  padding: 0 15px;
  border-radius: 8px;
  border: 1px solid transparent;
  background: transparent;
  color: var(--rb-text-secondary);
  font-size: 13.5px;
  font-weight: 550;
  cursor: pointer;
  transition: all 0.16s ease;
}

.mode-tab-btn:hover {
  color: var(--rb-text);
  background: var(--rb-surface-hover);
}

.mode-tab-btn.active {
  background: var(--rb-blue);
  color: #ffffff;
  font-weight: 600;
  box-shadow: 0 2px 8px rgba(0, 174, 236, 0.22);
}

.mode-num {
  font-family: var(--rb-font-mono);
  font-size: 11px;
  opacity: 0.78;
}

.import-single-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.45fr) minmax(300px, 0.95fr);
  gap: 16px;
  align-items: start;
}

.credential-panel {
  padding: 16px;
  margin-top: 6px;
}

.credential-panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}

.credential-panel-head strong {
  display: block;
  font-size: 13.5px;
  color: var(--rb-text);
}

.credential-panel-head p {
  margin: 3px 0 0;
  font-size: 12px;
  color: var(--rb-text-muted);
}

.credential-fields-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.credential-fields-grid :deep(.el-form-item) {
  margin-bottom: 0;
}

.submit-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
}

.status-sidebar {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.status-sidebar .card-header {
  margin-bottom: 0;
}

.task-live-card {
  padding: 16px;
}

.task-live-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.task-target-bvid {
  margin-top: 8px;
  font-size: 13px;
  color: var(--rb-blue);
  font-weight: 600;
  word-break: break-all;
}

.task-time-note {
  margin-top: 10px;
  font-size: 12px;
  color: var(--rb-text-muted);
}

.guide-steps {
  padding: 16px;
}

.guide-steps strong {
  display: block;
  font-size: 13px;
  color: var(--rb-text);
  margin-bottom: 8px;
}

.guide-steps ol {
  margin: 0;
  padding-left: 18px;
  display: grid;
  gap: 6px;
  font-size: 12.5px;
  line-height: 1.55;
  color: var(--rb-text-secondary);
}

.guide-steps code {
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--rb-surface);
  border: 1px solid var(--rb-border-soft);
  font-family: var(--rb-font-mono);
  font-size: 11.5px;
  color: var(--rb-blue);
}

@media (max-width: 960px) {
  .import-single-grid {
    grid-template-columns: 1fr;
  }

  .credential-fields-grid {
    grid-template-columns: 1fr;
  }
}
</style>

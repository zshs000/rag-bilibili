<template>
  <AppShell
    eyebrow="Video Import"
    title="把 B 站视频导入到知识库"
    subtitle="支持单视频导入和多行批量任务，完成后即可检索并提问。"
  >
    <el-tabs v-model="mode" class="import-tabs">
      <el-tab-pane label="单视频导入" name="single">
        <div class="page-grid">
      <section class="surface span-7 card-section">
        <div class="card-header">
          <div>
            <div class="eyebrow">Start Here</div>
            <h2>导入请求</h2>
            <p class="card-caption">支持输入 BV 号，或包含 BV 的完整 Bilibili 视频 URL。</p>
          </div>
          <StatusPill
            :label="taskState.submitting ? '创建中' : taskState.batch ? taskMeta.label : '准备导入'"
            :tone="taskState.batch ? taskMeta.tone : 'info'"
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

        <el-form label-position="top">
          <el-form-item label="BV 号或视频 URL">
            <el-input
              v-model.trim="form.bvidOrUrl"
              placeholder="例如 BV1DCfsBKExV 或 https://www.bilibili.com/video/BV1DCfsBKExV"
            />
          </el-form-item>
          <el-form-item label="SESSDATA">
            <el-input v-model.trim="form.sessdata" type="password" show-password />
          </el-form-item>
          <el-form-item label="bili_jct">
            <el-input v-model.trim="form.biliJct" type="password" show-password />
          </el-form-item>
          <el-form-item label="buvid3">
            <el-input v-model.trim="form.buvid3" type="password" show-password />
          </el-form-item>
        </el-form>

        <div class="surface-strong card-section">
          <div class="eyebrow">使用说明</div>
          <p class="card-caption">
            1. 先填写视频 BV 号或视频链接。2. 再补充导入所需凭证。3. 导入完成后，去视频列表查看结果并开始问答。
          </p>
          <div class="toolbar top-gap">
            <el-button type="primary" :loading="taskState.submitting" :disabled="taskRunning" @click="handleSubmit">开始导入</el-button>
            <el-button @click="clearCredentials">清除凭证</el-button>
          </div>
        </div>
      </section>

      <section class="surface span-5 card-section">
        <div class="card-header">
          <div>
            <div class="eyebrow">Feedback</div>
            <h2>执行反馈</h2>
          </div>
        </div>

        <div class="stack">
          <div class="surface-strong card-section">
            <strong>请求状态</strong>
            <p class="card-caption top-gap">{{ requestState }}</p>
          </div>
          <div class="surface-strong card-section">
            <strong>填写建议</strong>
            <p class="card-caption top-gap">
              创建任务后会在后台继续导入，离开页面后可在批量导入历史中查看。凭证不会保存到浏览器存储中。
            </p>
          </div>
          <div v-if="taskState.batch" class="surface-strong card-section">
            <strong>导入任务 #{{ taskState.batch.id }}</strong>
            <div class="top-gap flow-meta">
              <StatusPill :label="taskMeta.label" :tone="taskMeta.tone" />
              <span class="badge-inline code-text">{{ taskItem?.bvid || taskItem?.originalInput }}</span>
            </div>
            <p v-if="taskItem?.failReason" class="card-caption top-gap">{{ taskItem.failReason }}</p>
            <p class="card-caption top-gap">创建时间：{{ formatDateTime(taskState.batch.createTime) }}</p>
            <div class="toolbar top-gap">
              <el-button v-if="taskRunning && taskState.polling" @click="stopPolling">停止刷新进度</el-button>
              <el-button
                v-if="taskRunning"
                :loading="taskState.refreshing"
                @click="refreshTask"
              >{{ taskState.polling ? "刷新进度" : "继续刷新进度" }}</el-button>
              <el-button @click="showTaskHistory">查看任务历史</el-button>
              <RouterLink to="/videos">
                <el-button type="primary" plain>查看视频列表</el-button>
              </RouterLink>
            </div>
          </div>
        </div>
      </section>
        </div>
      </el-tab-pane>
      <el-tab-pane label="批量导入" name="batch">
        <BatchImportPanel ref="batchPanel" />
      </el-tab-pane>
      <el-tab-pane label="从 B站选择" name="source">
        <BilibiliSourceBrowser />
      </el-tab-pane>
    </el-tabs>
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
  if (!taskState.value.batch) return inlineError.value ? "任务尚未创建，请检查输入或稍后重试。" : "等待提交。";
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

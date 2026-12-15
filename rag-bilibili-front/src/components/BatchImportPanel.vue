<template>
  <div class="batch-layout">
    <section class="surface card-section">
      <div class="card-header">
        <div>
          <h2>多行批量入库</h2>
          <p class="card-caption">每行填写一个 BV 号或 B 站视频链接，单批最多 50 个，后台双并发稳态抓取。</p>
        </div>
        <StatusPill :label="`${inputCount} / 50`" :tone="inputCount > 50 ? 'danger' : 'primary'" />
      </div>

      <el-alert v-if="inlineError" class="alert-inline" type="error" :title="inlineError" show-icon />

      <el-form label-position="top">
        <el-form-item label="待导入视频列表（每行一条）">
          <el-input
            v-model="form.inputText"
            type="textarea"
            :rows="7"
            resize="vertical"
            placeholder="BV1DCfsBKExV&#10;https://www.bilibili.com/video/BV1iH3763Ezm"
          />
        </el-form-item>

        <div class="batch-cred-box rb-subcard">
          <div class="batch-cred-head">
            <span>B 站访问凭证</span>
            <el-button size="small" text @click="clearCredentials">清空</el-button>
          </div>
          <p class="card-caption">凭证不写入浏览器存储；后台加密暂存 30 分钟，批次成功后立即清除。到期重试请重新填写下方三项凭证。</p>
          <div class="batch-cred-grid">
            <el-form-item label="SESSDATA">
              <el-input v-model.trim="form.sessdata" type="password" show-password />
            </el-form-item>
            <el-form-item label="bili_jct">
              <el-input v-model.trim="form.biliJct" type="password" show-password />
            </el-form-item>
            <el-form-item label="buvid3">
              <el-input v-model.trim="form.buvid3" type="password" show-password />
            </el-form-item>
          </div>
        </div>
      </el-form>

      <div class="toolbar top-gap">
        <el-button type="primary" :loading="submitting" @click="createBatch">创建批量导入任务</el-button>
      </div>
    </section>

    <section class="surface card-section">
      <div class="card-header">
        <div>
          <h2>当前批次执行详情</h2>
          <p class="card-caption">可查看单条视频处理进度，或针对失败项一键重试。</p>
        </div>
        <StatusPill v-if="selectedBatch" :label="batchStatusLabel(selectedBatch.status)" :tone="batchTone(selectedBatch.status)" />
      </div>

      <template v-if="selectedBatch">
        <el-progress :percentage="progressPercentage" :status="selectedBatch.failedCount ? 'warning' : undefined" />

        <div class="summary-pills top-gap">
          <span class="badge-inline">成功 {{ selectedBatch.succeededCount }}</span>
          <span class="badge-inline">导入中 {{ selectedBatch.runningCount }}</span>
          <span class="badge-inline">排队 {{ selectedBatch.queuedCount }}</span>
          <span class="badge-inline">跳过 {{ selectedBatch.skippedCount }}</span>
          <span class="badge-inline">失败 {{ selectedBatch.failedCount }}</span>
        </div>

        <div class="toolbar top-gap">
          <el-button
            v-if="selectedBatch.failedCount"
            type="primary"
            size="small"
            plain
            :loading="retrying"
            @click="retryFailed"
          >
            仅重试失败项
          </el-button>
          <el-button size="small" @click="refreshSelected()">手动刷新</el-button>
        </div>

        <div class="item-list top-gap">
          <article v-for="item in selectedBatch.items" :key="item.id" class="rb-subcard item-card">
            <div class="item-title-row">
              <strong class="item-input code-text">{{ item.bvid || item.originalInput }}</strong>
              <StatusPill :label="itemStatusLabel(item.status)" :tone="itemTone(item.status)" />
            </div>
            <p v-if="item.failReason" class="fail-text">{{ item.failReason }}</p>
          </article>
        </div>
      </template>
      <div v-else class="batch-empty-hint rb-subcard">
        创建新批量任务，或从下方“最近批次记录”中点击任意批次查看明细。
      </div>
    </section>

    <section class="surface card-section batch-history">
      <div class="card-header">
        <div>
          <h2>最近批次记录</h2>
        </div>
        <el-button size="small" :loading="loadingHistory" @click="loadHistory">刷新记录</el-button>
      </div>
      <div v-if="history.length" class="history-list">
        <button
          v-for="batch in history"
          :key="batch.id"
          type="button"
          class="history-row"
          :class="{ active: selectedBatch?.id === batch.id }"
          @click="selectBatch(batch.id)"
        >
          <span class="history-left">
            <strong class="code-text">#{{ batch.id }}</strong>
            <span class="muted">{{ batch.createTime }}</span>
          </span>
          <span class="history-right">
            <StatusPill :label="batchStatusLabel(batch.status)" :tone="batchTone(batch.status)" />
            <span class="code-text">{{ finishedCount(batch) }} / {{ batch.totalCount }}</span>
          </span>
        </button>
      </div>
      <p v-else class="card-caption">暂无批量导入历史记录。</p>
    </section>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from "vue";
import { ElMessage } from "element-plus";
import { videoImportBatchesApi } from "../api/video-import-batches";
import { notifyError } from "../utils/error";
import StatusPill from "./StatusPill.vue";

const POLL_INTERVAL = 2000;
const form = reactive({ inputText: "", sessdata: "", biliJct: "", buvid3: "" });
const inlineError = ref("");
const submitting = ref(false);
const retrying = ref(false);
const loadingHistory = ref(false);
const history = ref([]);
const selectedBatch = ref(null);
let pollTimer = null;
let pollGeneration = 0;
let disposed = false;

const inputs = computed(() => form.inputText.split(/\r?\n/).map((value) => value.trim()).filter(Boolean));
const inputCount = computed(() => inputs.value.length);
const progressPercentage = computed(() => {
  if (!selectedBatch.value?.totalCount) return 0;
  return Math.round((finishedCount(selectedBatch.value) / selectedBatch.value.totalCount) * 100);
});

onMounted(loadHistory);
onBeforeUnmount(() => {
  disposed = true;
  stopPolling();
});
defineExpose({ openBatch });

async function openBatch(id) {
  await loadHistory();
  await selectBatch(id);
}

async function createBatch() {
  inlineError.value = "";
  if (!inputCount.value || !form.sessdata || !form.biliJct || !form.buvid3) {
    inlineError.value = "请填写至少一个视频和 3 个凭证字段。";
    return;
  }
  if (inputCount.value > 50) {
    inlineError.value = "单批最多导入 50 个视频。";
    return;
  }
  submitting.value = true;
  try {
    selectedBatch.value = await videoImportBatchesApi.create({
      inputs: inputs.value,
      sessdata: form.sessdata,
      biliJct: form.biliJct,
      buvid3: form.buvid3,
    });
    ElMessage.success("批量导入任务已创建");
    await loadHistory();
    startPolling();
  } catch (error) {
    inlineError.value = notifyError(error).message;
  } finally {
    submitting.value = false;
  }
}

async function loadHistory() {
  loadingHistory.value = true;
  try {
    history.value = await videoImportBatchesApi.list();
  } catch (error) {
    notifyError(error);
  } finally {
    loadingHistory.value = false;
  }
}

async function selectBatch(id) {
  if (disposed) return;
  stopPolling();
  const generation = pollGeneration;
  try {
    const batch = await videoImportBatchesApi.detail(id);
    if (generation !== pollGeneration) return;
    selectedBatch.value = batch;
    if (selectedBatch.value.status === "RUNNING") startPolling();
  } catch (error) {
    notifyError(error);
  }
}

async function refreshSelected(batchId = selectedBatch.value?.id, generation = pollGeneration) {
  if (!batchId) return false;
  try {
    const batch = await videoImportBatchesApi.detail(batchId);
    if (generation !== pollGeneration || selectedBatch.value?.id !== batchId) return false;
    selectedBatch.value = batch;
    if (selectedBatch.value.status !== "RUNNING") {
      stopPolling();
      await loadHistory();
    }
    return true;
  } catch (error) {
    if (generation === pollGeneration) {
      stopPolling();
      notifyError(error);
    }
    return false;
  }
}

async function retryFailed() {
  inlineError.value = "";
  const values = [form.sessdata, form.biliJct, form.buvid3];
  if (values.some(Boolean) && !values.every(Boolean)) {
    inlineError.value = "请完整填写 3 个凭证字段后重试。";
    return;
  }
  const credentials = values.every(Boolean)
    ? { sessdata: form.sessdata, biliJct: form.biliJct, buvid3: form.buvid3 }
    : undefined;
  retrying.value = true;
  try {
    selectedBatch.value = await videoImportBatchesApi.retryFailed(selectedBatch.value.id, credentials);
    ElMessage.success("失败项已重新排队");
    startPolling();
  } catch (error) {
    inlineError.value = notifyError(error).message;
  } finally {
    retrying.value = false;
  }
}

function startPolling() {
  if (disposed) return;
  stopPolling();
  if (selectedBatch.value?.status !== "RUNNING") return;
  const batchId = selectedBatch.value.id;
  const generation = pollGeneration;
  schedulePoll(batchId, generation);
}

function schedulePoll(batchId, generation) {
  pollTimer = window.setTimeout(async () => {
    pollTimer = null;
    const refreshed = await refreshSelected(batchId, generation);
    if (refreshed && generation === pollGeneration && selectedBatch.value?.status === "RUNNING") {
      schedulePoll(batchId, generation);
    }
  }, POLL_INTERVAL);
}

function stopPolling() {
  pollGeneration += 1;
  if (pollTimer) window.clearTimeout(pollTimer);
  pollTimer = null;
}

function clearCredentials() {
  form.sessdata = "";
  form.biliJct = "";
  form.buvid3 = "";
  ElMessage.success("凭证已清除");
}

function finishedCount(batch) {
  return (batch.succeededCount || 0) + (batch.skippedCount || 0) + (batch.failedCount || 0);
}

function batchStatusLabel(status) {
  return { RUNNING: "处理中", COMPLETED: "已完成", PARTIAL_FAILED: "部分失败" }[status] || status;
}

function itemStatusLabel(status) {
  return { QUEUED: "排队中", RUNNING: "导入中", SUCCEEDED: "成功", SKIPPED: "已跳过", FAILED: "失败" }[status] || status;
}

function batchTone(status) {
  return status === "COMPLETED" ? "success" : status === "PARTIAL_FAILED" ? "danger" : "warning";
}

function itemTone(status) {
  if (status === "SUCCEEDED") return "success";
  if (status === "FAILED") return "danger";
  if (status === "SKIPPED") return "warning";
  return "info";
}
</script>

<style scoped>
.batch-layout {
  display: grid;
  grid-template-columns: minmax(0, 1.1fr) minmax(0, 0.9fr);
  gap: 16px;
}

.batch-history {
  grid-column: 1 / -1;
}

.batch-cred-box {
  padding: 14px;
}

.batch-cred-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--rb-text-secondary);
}

.batch-cred-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.batch-cred-grid :deep(.el-form-item) {
  margin-bottom: 0;
}

.summary-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.item-list,
.history-list {
  display: grid;
  gap: 8px;
  max-height: 380px;
  overflow-y: auto;
}

.item-card {
  padding: 11px 14px;
}

.item-title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.item-input {
  font-size: 13px;
  min-width: 0;
  overflow-wrap: anywhere;
}

.fail-text {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--rb-danger);
}

.batch-empty-hint {
  padding: 28px 18px;
  text-align: center;
  font-size: 13px;
  color: var(--rb-text-secondary);
}

.history-row {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 11px 14px;
  border: 1px solid var(--rb-border);
  border-radius: 10px;
  background: var(--rb-surface-muted);
  color: var(--rb-text);
  cursor: pointer;
  transition: all 0.15s ease;
}

.history-row:hover,
.history-row.active {
  border-color: var(--rb-blue);
  background: var(--rb-blue-soft);
}

.history-left,
.history-right {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  font-size: 13px;
}

@media (max-width: 900px) {
  .batch-layout {
    grid-template-columns: 1fr;
  }
  .batch-history {
    grid-column: auto;
  }
  .batch-cred-grid {
    grid-template-columns: 1fr;
  }
}
</style>

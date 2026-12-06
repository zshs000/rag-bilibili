import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

import { createSingleVideoImportTask } from "../src/utils/single-video-import-task.js";

const component = readFileSync(new URL("../src/views/ImportView.vue", import.meta.url), "utf8");
const script = component.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import[\s\S]*?;\r?\n/gm, "");

function batch(itemStatus, failReason = null) {
  return {
    id: 11,
    status: ["QUEUED", "RUNNING"].includes(itemStatus) ? "RUNNING" : itemStatus === "FAILED" ? "PARTIAL_FAILED" : "COMPLETED",
    items: [{ id: 1, status: itemStatus, bvid: "BV1234567890", failReason }],
  };
}

function createView() {
  let unmount;
  const writes = [];
  const creates = [];
  const notifications = [];
  const timers = new Map();
  let nextTimerId = 1;
  let detail = batch("RUNNING");
  const context = vm.createContext({
    ref: (value) => ({ value }),
    reactive: (value) => value,
    computed: (getter) => ({ get value() { return getter(); } }),
    nextTick: async () => {},
    onBeforeUnmount(callback) { unmount = callback; },
    sessionStorage: { removeItem() {}, setItem: (...args) => writes.push(args) },
    ElMessage: { success: (message) => notifications.push(message) },
    notifyError: (error) => ({ message: error.message }),
    formatDateTime: (value) => value,
    videoImportBatchesApi: {
      create: async (payload) => { creates.push(payload); return batch("QUEUED"); },
      detail: async () => detail,
    },
    createSingleVideoImportTask: (options) => createSingleVideoImportTask({
      ...options,
      schedule(callback) { const id = nextTimerId++; timers.set(id, callback); return id; },
      unschedule(id) { timers.delete(id); },
    }),
  });
  vm.runInContext(`${script}\nglobalThis.view = { form, handleSubmit, refreshTask, stopPolling, showTaskHistory, batchPanel, mode, taskState, taskMeta, requestState, inlineError };`, context);
  return {
    ...context.view, creates, writes, notifications, timers,
    setDetail(value) { detail = value; },
    unmount: () => unmount(),
  };
}

test("single import creates a queued task and never stores credentials", async () => {
  const view = createView();
  Object.assign(view.form, { bvidOrUrl: "BV1234567890", sessdata: "secret", biliJct: "csrf", buvid3: "device" });
  await view.handleSubmit();
  assert.deepEqual(view.creates, [{ inputs: ["BV1234567890"], sessdata: "secret", biliJct: "csrf", buvid3: "device" }]);
  assert.equal(view.taskMeta.value.label, "排队中");
  assert.match(view.requestState.value, /等待后台处理/);
  assert.deepEqual(view.notifications, ["导入任务已创建"]);
  assert.equal(view.writes.length, 0);
  await view.handleSubmit();
  assert.equal(view.creates.length, 1);
  view.unmount();
  assert.equal(view.timers.size, 0);
});

test("single import presents running, success, skipped and failure distinctly", async (t) => {
  for (const [status, label] of [["RUNNING", "导入中"], ["SUCCEEDED", "导入成功"], ["SKIPPED", "已跳过"], ["FAILED", "导入失败"]]) {
    await t.test(status, async () => {
      const view = createView();
      Object.assign(view.form, { bvidOrUrl: "BV1234567890", sessdata: "secret", biliJct: "csrf", buvid3: "device" });
      await view.handleSubmit();
      view.setDetail(batch(status, status === "FAILED" ? "字幕暂不可用" : null));
      await view.refreshTask();
      assert.equal(view.taskMeta.value.label, label);
      if (status === "FAILED") {
        assert.equal(view.taskState.value.batch.items[0].failReason, "字幕暂不可用");
        assert.match(view.requestState.value, /导入失败/);
      }
      view.unmount();
    });
  }
});

test("stopping polling retains the task and resume queries its progress", async () => {
  const view = createView();
  Object.assign(view.form, { bvidOrUrl: "BV1234567890", sessdata: "secret", biliJct: "csrf", buvid3: "device" });
  await view.handleSubmit();
  view.stopPolling();
  assert.equal(view.taskState.value.batch.id, 11);
  assert.equal(view.taskState.value.polling, false);
  assert.equal(view.timers.size, 0);
  assert.match(view.requestState.value, /后台任务继续执行/);
  view.setDetail(batch("SUCCEEDED"));
  await view.refreshTask();
  assert.equal(view.taskMeta.value.label, "导入成功");
  view.unmount();
});

test("opening task history switches the tab and refreshes/selects the created batch", async () => {
  const view = createView();
  Object.assign(view.form, { bvidOrUrl: "BV1234567890", sessdata: "secret", biliJct: "csrf", buvid3: "device" });
  await view.handleSubmit();
  const opened = [];
  view.batchPanel.value = { async openBatch(id) { opened.push({ id, mode: view.mode.value }); } };
  await view.showTaskHistory();
  assert.deepEqual(opened, [{ id: 11, mode: "batch" }]);
  view.unmount();
});

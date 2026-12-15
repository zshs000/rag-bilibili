import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

const component = readFileSync(new URL("../src/components/BatchImportPanel.vue", import.meta.url), "utf8");
const script = component.match(/<script setup>([\s\S]*?)<\/script>/)[1]
  .replace(/^import .*;\r?\n/gm, "");

function deferred() {
  let resolve;
  const promise = new Promise((done) => { resolve = done; });
  return { promise, resolve };
}

function createPanel(api) {
  let unmount;
  const timers = new Map();
  let nextTimer = 1;
  const context = vm.createContext({
    ref: (value) => ({ value }),
    reactive: (value) => value,
    computed: (getter) => ({ get value() { return getter(); } }),
    onMounted() {},
    onBeforeUnmount(callback) { unmount = callback; },
    defineExpose() {},
    ElMessage: { success() {} },
    notifyError: (error) => error,
    videoImportBatchesApi: api,
    window: {
      setTimeout(callback) { const id = nextTimer++; timers.set(id, callback); return id; },
      clearTimeout(id) { timers.delete(id); },
    },
  });
  vm.runInContext(`${script}\nglobalThis.panel = { form, openBatch, createBatch, retryFailed, selectedBatch, inlineError };`, context);
  return { ...context.panel, timers, unmount: () => unmount() };
}

test("离开导入页后，迟到的任务历史请求不会打开详情或启动轮询", async () => {
  const history = deferred();
  let detailReads = 0;
  const panel = createPanel({
    list: () => history.promise,
    detail: async () => { detailReads += 1; return { id: 7, status: "RUNNING" }; },
  });
  const opening = panel.openBatch(7);
  panel.unmount();
  history.resolve([]);
  await opening;
  assert.equal(detailReads, 0);
  assert.equal(panel.timers.size, 0);
});

test("离开导入页后，迟到的创建结果不会重启批次轮询", async () => {
  const created = deferred();
  const panel = createPanel({ create: () => created.promise, list: async () => [] });
  Object.assign(panel.form, { inputText: "BV1234567890", sessdata: "secret", biliJct: "csrf", buvid3: "device" });
  const creating = panel.createBatch();
  panel.unmount();
  created.resolve({ id: 7, status: "RUNNING" });
  await creating;
  assert.equal(panel.timers.size, 0);
});

test("重试复用完整凭证输入，空输入仍可请求后台暂存凭证", async () => {
  const requests = [];
  const panel = createPanel({
    retryFailed: async (...args) => { requests.push(args); return { id: 7, status: "RUNNING" }; },
  });
  panel.selectedBatch.value = { id: 7, status: "PARTIAL_FAILED" };
  await panel.retryFailed();
  assert.deepEqual(requests[0], [7, undefined]);
  Object.assign(panel.form, { sessdata: "secret", biliJct: "csrf", buvid3: "device" });
  await panel.retryFailed();
  assert.deepEqual(JSON.parse(JSON.stringify(requests[1])), [7, { sessdata: "secret", biliJct: "csrf", buvid3: "device" }]);
  panel.unmount();
});

test("重试拦截不完整凭证，过期错误保留重新填写提示", async () => {
  let requests = 0;
  const panel = createPanel({
    retryFailed: async () => {
      requests += 1;
      throw { code: 2012, message: "导入凭证已过期，请重新填写 B站凭证后重试" };
    },
  });
  panel.selectedBatch.value = { id: 7, status: "PARTIAL_FAILED" };
  panel.form.sessdata = "secret";
  await panel.retryFailed();
  assert.equal(requests, 0);
  assert.match(panel.inlineError.value, /完整填写/);
  panel.form.sessdata = "";
  await panel.retryFailed();
  assert.equal(requests, 1);
  assert.match(panel.inlineError.value, /已过期.*重新填写/);
  assert.equal(panel.selectedBatch.value.status, "PARTIAL_FAILED");
  panel.unmount();
});

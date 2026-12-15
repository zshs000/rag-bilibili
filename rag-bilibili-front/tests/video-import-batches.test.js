import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

import { devServer } from "../src/mock/dev-server.js";

const source = readFileSync(new URL("../src/api/video-import-batches.js", import.meta.url), "utf8")
  .replace(/^import .*;\r?\n/gm, "")
  .replace(/^export /gm, "");

test("批次重试 API 转发可选凭证请求体", async () => {
  const requests = [];
  const api = vm.runInNewContext(`${source}\nvideoImportBatchesApi;`, {
    http: { post: (...args) => requests.push(args) },
    isDeveloperModeEnabled: () => false,
  });
  const credentials = { sessdata: "secret", biliJct: "csrf", buvid3: "device" };
  api.retryFailed(7);
  api.retryFailed(7, credentials);
  assert.deepEqual(requests, [
    ["/video-import-batches/7/retry-failed", undefined],
    ["/video-import-batches/7/retry-failed", credentials],
  ]);
});

test("开发模式过期重试要求新凭证且不保存凭证内容", async () => {
  const storage = new Map();
  globalThis.localStorage = {
    getItem: (key) => storage.get(key) ?? null,
    setItem: (key, value) => storage.set(key, value),
  };
  globalThis.window = { setTimeout: (callback) => setTimeout(callback, 0) };
  const credentials = { sessdata: "secret-sess", biliJct: "secret-csrf", buvid3: "secret-device" };
  const batch = await devServer.createVideoImportBatch({ inputs: ["不是视频"], ...credentials });
  assert.equal(batch.status, "PARTIAL_FAILED");
  await assert.rejects(devServer.retryFailedVideoImports(batch.id), (error) => error.code === 2012);
  const retried = await devServer.retryFailedVideoImports(batch.id, credentials);
  assert.equal(retried.status, "RUNNING");
  assert.equal(retried.items[0].status, "QUEUED");
  assert.equal(retried.items[0].retryCount, 1);
  assert.equal(Object.hasOwn(retried, "credentialsExpireAt"), false);
  const stored = storage.get("rag-bilibili-dev-db");
  for (const value of Object.values(credentials)) assert.equal(stored.includes(value), false);
});

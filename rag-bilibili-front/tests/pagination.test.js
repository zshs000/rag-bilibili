import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import { computed, nextTick, reactive, ref, watch } from "vue";

import { devServer } from "../src/mock/dev-server.js";

const storage = new Map();
globalThis.localStorage = {
  getItem: (key) => storage.get(key) ?? null,
  setItem: (key, value) => storage.set(key, value),
};
globalThis.window = { setTimeout: (callback) => setTimeout(callback, 0) };

function seedDatabase() {
  const videos = Array.from({ length: 65 }, (_, index) => ({
    id: index + 1,
    title: `视频 ${index + 1}`,
    bvid: `BV${index + 1}`,
    status: index % 2 ? "FAILED" : "SUCCESS",
  }));
  storage.set("rag-bilibili-dev-db", JSON.stringify({
    videos,
    sessions: [
      { id: 3, sessionType: "SINGLE_VIDEO", videoTitle: "RAG 实践" },
      { id: 2, sessionType: "ALL_VIDEOS", videoTitle: null },
      { id: 1, sessionType: "SINGLE_VIDEO", videoTitle: "Java 实践" },
    ],
    messages: { 3: Array.from({ length: 65 }, (_, index) => ({ id: index + 1 })) },
  }));
}

test("mock 视频分页按 ID 倒序且翻页不重不漏", async () => {
  seedDatabase();
  const ids = [];
  let beforeId;
  let page;
  do {
    page = await devServer.pageVideos({ limit: 30, beforeId });
    ids.push(...page.items.map((item) => item.id));
    beforeId = page.nextCursor;
  } while (page.hasMore);
  assert.deepEqual(ids, Array.from({ length: 65 }, (_, index) => 65 - index));
  assert.equal(page.nextCursor, null);
});

test("mock 搜索先过滤标题、BV 与状态，再生成游标", async () => {
  seedDatabase();
  const page = await devServer.pageVideos({ q: "BV6", status: "SUCCESS", limit: 2 });
  assert.deepEqual(page.items.map((item) => item.id), [65, 63]);
  assert.equal(page.nextCursor, 63);
  assert.equal(page.hasMore, true);
  const rest = await devServer.pageVideos({ q: "BV6", status: "SUCCESS", limit: 2, beforeId: 63 });
  assert.deepEqual(rest.items.map((item) => item.id), [61]);
  const sessions = await devServer.pageSessions({ q: "全部视频" });
  assert.deepEqual(sessions.items.map((item) => item.id), [2]);
});

test("mock 消息取最近一页并按 ID 升序返回，后续页向前加载", async () => {
  seedDatabase();
  const latest = await devServer.pageMessages(3, { limit: 30 });
  assert.deepEqual(latest.items.map((item) => item.id), Array.from({ length: 30 }, (_, index) => index + 36));
  assert.equal(latest.nextCursor, 36);
  const older = await devServer.pageMessages(3, { beforeId: latest.nextCursor, limit: 30 });
  assert.deepEqual(older.items.map((item) => item.id), Array.from({ length: 30 }, (_, index) => index + 6));
  await assert.rejects(devServer.pageMessages(999), (error) => error.code === 3001);
  await assert.rejects(devServer.pageVideos({ limit: 101 }), (error) => error.code === 400);
});

async function setupScript(filename, bindings, exposed) {
  const source = await readFile(new URL(`../src/${filename}`, import.meta.url), "utf8");
  const script = source.match(/<script setup>([\s\S]*?)<\/script>/)[1]
    .replace(/^import .*;\r?\n/gm, "");
  const scope = {
    ref, reactive, computed, watch,
    onBeforeUnmount() {},
    ...bindings,
  };
  return new Function(...Object.keys(scope), `${script}\nreturn { ${exposed.join(", ")} };`)(...Object.values(scope));
}

function deferred() {
  let resolve;
  const promise = new Promise((done) => { resolve = done; });
  return { promise, resolve };
}

test("视频搜索的旧响应不覆盖新的搜索结果", async () => {
  const first = deferred();
  const second = deferred();
  const requests = [];
  const view = await setupScript("views/VideosView.vue", {
    videosApi: { page: (params) => { requests.push(params); return requests.length === 1 ? first.promise : second.promise; } },
    sessionsApi: {},
    useRouter: () => ({}),
    VIDEO_STATUS_META: {},
    notifyError: (error) => error,
  }, ["videos", "keyword", "loadVideos", "loading"]);
  view.keyword.value = "新的搜索";
  await nextTick();
  const load = view.loadVideos();
  second.resolve({ items: [{ id: 8 }], hasMore: false, nextCursor: null });
  await load;
  first.resolve({ items: [{ id: 9 }], hasMore: true, nextCursor: 9 });
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(requests[1].q, "新的搜索");
  assert.deepEqual(view.videos.value.map((item) => item.id), [8]);
  assert.equal(view.loading.value, false);
});

test("视频选择器在选择单视频时才请求，关闭后忽略未完成请求", async () => {
  const request = deferred();
  const requests = [];
  const props = reactive({ modelValue: false, presetVideoId: null });
  const dialog = await setupScript("components/SessionDialog.vue", {
    defineProps: () => props,
    defineEmits: () => () => {},
    SESSION_TYPE_OPTIONS: [],
    videosApi: { page: (params) => { requests.push(params); return request.promise; } },
    normalizeError: (error) => error,
  }, ["form", "videos"]);
  props.modelValue = true;
  await nextTick();
  assert.equal(requests.length, 0);
  dialog.form.sessionType = "SINGLE_VIDEO";
  await nextTick();
  assert.equal(requests.length, 1);
  assert.equal(requests[0].status, "SUCCESS");
  props.modelValue = false;
  await nextTick();
  request.resolve({ items: [{ id: 7 }], hasMore: false, nextCursor: null });
  await new Promise((resolve) => setImmediate(resolve));
  assert.deepEqual(dialog.videos.value, []);
});

test("预选视频详情的迟到响应不覆盖用户刚选中的视频", async () => {
  const detail = deferred();
  const props = reactive({ modelValue: true, presetVideoId: 100 });
  const dialog = await setupScript("components/SessionDialog.vue", {
    defineProps: () => props,
    defineEmits: () => () => {},
    SESSION_TYPE_OPTIONS: [],
    videosApi: {
      page: async ({ q }) => ({ items: q ? [] : [{ id: 2, title: "新选择" }], hasMore: false, nextCursor: null }),
      detail: () => detail.promise,
    },
    normalizeError: (error) => error,
  }, ["form", "selectedVideo", "videoOptions", "rememberSelectedVideo", "searchVideos"]);
  await new Promise((resolve) => setImmediate(resolve));
  dialog.form.videoId = 2;
  dialog.rememberSelectedVideo(2);
  detail.resolve({ id: 100, title: "预选视频" });
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(dialog.selectedVideo.value.id, 2);
  dialog.searchVideos("其他关键词");
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(dialog.form.videoId, 2);
  assert.deepEqual(dialog.videoOptions.value.map((video) => video.id), [2]);
});

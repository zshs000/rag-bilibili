import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

const component = readFileSync(new URL("../src/views/ChatView.vue", import.meta.url), "utf8");
const script = component.match(/<script setup>([\s\S]*?)<\/script>/)[1]
  .replace(/^import[\s\S]*?;\r?\n/gm, "")
  .replace(/\r?\nloadSession\(\);/, "");

function deferred() {
  let resolve;
  let reject;
  const promise = new Promise((done, fail) => { resolve = done; reject = fail; });
  return { promise, resolve, reject };
}

function createChat() {
  const requests = [];
  const notifications = [];
  const errors = [];
  let historyReads = 0;
  let fullListReads = 0;
  let unmount;
  const pageRequests = [];
  let sessionReads = 0;
  let sessionLoader = async () => ({ id: 1 });
  let historyLoader = async () => [];
  const context = vm.createContext({
    AbortController, Date, Math, Number, Error, setTimeout, clearTimeout,
    ref: (value) => ({ value }),
    onBeforeUnmount(callback) { unmount = callback; },
    useRoute: () => ({ params: { sessionId: "1" } }),
    useRouter: () => ({ replace: async () => {} }),
    sessionsApi: { detail: async () => { sessionReads += 1; return sessionLoader(); } },
    messagesApi: {
      stream(sessionId, payload, handlers, signal) {
        const pending = deferred();
        requests.push({ sessionId, payload, handlers, signal, pending });
        return pending.promise;
      },
      async list() { fullListReads += 1; historyReads += 1; return historyLoader(); },
      async page(sessionId, params) {
        historyReads += 1;
        pageRequests.push({ sessionId, params });
        const result = await historyLoader(params);
        return Array.isArray(result) ? { items: result, nextCursor: null, hasMore: false } : result;
      },
    },
    ElMessage: {
      success: (message) => notifications.push(["success", message]),
      warning: (message) => notifications.push(["warning", message]),
    },
    notifyError(error) { errors.push(error); return { message: error.message }; },
    MESSAGE_ROLE_META: {},
    logger: { info() {} },
    formatDateTime: (value) => value,
  });
  vm.runInContext(`${script}\nglobalThis.chat = { sendMessage, abortStream, loadSession, reloadSession, loadEarlierMessages, draft, messages, streaming, inlineError, historyCursor, hasMoreHistory };`, context);
  return {
    ...context.chat, requests, notifications, errors,
    historyReads: () => historyReads,
    fullListReads: () => fullListReads,
    pageRequests,
    unmount: () => unmount(),
    sessionReads: () => sessionReads,
    setSessionLoader(loader) { sessionLoader = loader; },
    setHistoryLoader(loader) { historyLoader = loader; },
  };
}

test("a stream without a real end never reports success or reloads history", async () => {
  const chat = createChat();
  chat.draft.value = "question";
  const sending = chat.sendMessage();
  const request = chat.requests[0];
  request.handlers.start({ type: "start", userMessageId: 1 });
  request.handlers.content({ type: "content", delta: "partial" });
  request.pending.resolve();
  await sending;
  assert.equal(chat.notifications.some(([level]) => level === "success"), false);
  assert.equal(chat.historyReads(), 0);
  assert.match(chat.inlineError.value, /中断|结束/);
  assert.equal(chat.messages.value[1].content, "partial");
});

test("a real end completes the response and releases the active request", async () => {
  const chat = createChat();
  chat.draft.value = "question";
  const sending = chat.sendMessage();
  const request = chat.requests[0];
  request.handlers.start({ type: "start", userMessageId: 1 });
  request.handlers.content({ type: "content", delta: "answer" });
  request.handlers.end({ type: "end", assistantMessageId: 2, fullContent: "answer", sources: [] });
  request.pending.resolve();
  await sending;
  assert.equal(chat.notifications.filter(([level]) => level === "success").length, 1);
  assert.equal(chat.historyReads(), 0);
  assert.equal(chat.messages.value[0].id, 1);
  assert.equal(chat.messages.value[1].id, 2);
  assert.equal(chat.messages.value[1].content, "answer");
  assert.equal(chat.streaming.value, false);
});

test("cancel retains pending text and ignores late content and success", async () => {
  const chat = createChat();
  chat.draft.value = "question";
  const sending = chat.sendMessage();
  const request = chat.requests[0];
  request.handlers.start({ type: "start", userMessageId: 1 });
  request.handlers.content({ type: "content", delta: "partial" });
  chat.abortStream();
  assert.equal(request.signal.aborted, true);
  request.handlers.content({ type: "content", delta: "late" });
  request.handlers.end({ type: "end", fullContent: "incorrect late completion" });
  request.pending.resolve();
  await sending;
  assert.equal(chat.messages.value[1].content, "partial");
  assert.equal(chat.historyReads(), 0);
  assert.equal(chat.notifications.some(([level]) => level === "success"), false);
  assert.equal(chat.streaming.value, false);
});

test("a pending request cannot be replaced by a repeated submit", async () => {
  const chat = createChat();
  chat.draft.value = "question";
  const sending = chat.sendMessage();
  const repeated = chat.sendMessage();
  try {
    assert.equal(chat.requests.length, 1);
  } finally {
    chat.abortStream();
    chat.requests.forEach(({ pending }) => pending.reject(Object.assign(new Error("stopped"), { name: "AbortError" })));
    await Promise.allSettled([sending, repeated]);
  }
  assert.equal(chat.messages.value.length, 0);
  assert.equal(chat.draft.value, "question");
});

test("a server error keeps partial content and reports failure", async () => {
  const chat = createChat();
  chat.draft.value = "question";
  const sending = chat.sendMessage();
  const request = chat.requests[0];
  request.handlers.start({ type: "start", userMessageId: 1 });
  request.handlers.content({ type: "content", delta: "partial" });
  try {
    request.handlers.error({ type: "error", message: "generation failed" });
  } catch (error) {
    request.pending.reject(error);
  }
  await sending;
  assert.equal(chat.messages.value[1].content, "partial");
  assert.equal(chat.inlineError.value, "generation failed");
  assert.equal(chat.historyReads(), 0);
  assert.equal(chat.notifications.some(([level]) => level === "success"), false);
});

test("callbacks from a stopped request cannot change the next request", async () => {
  const chat = createChat();
  chat.draft.value = "first question";
  const first = chat.sendMessage();
  const oldRequest = chat.requests[0];
  oldRequest.handlers.start({ type: "start", userMessageId: 1 });
  oldRequest.handlers.content({ type: "content", delta: "first partial" });
  chat.abortStream();
  oldRequest.pending.reject(Object.assign(new Error("stopped"), { name: "AbortError" }));
  await first;

  chat.draft.value = "second question";
  const second = chat.sendMessage();
  const currentRequest = chat.requests[1];
  currentRequest.handlers.start({ type: "start", userMessageId: 2 });
  oldRequest.handlers.content({ type: "content", delta: "stale" });
  oldRequest.handlers.end({ type: "end", fullContent: "stale" });
  currentRequest.handlers.content({ type: "content", delta: "second partial" });
  chat.abortStream();
  assert.equal(currentRequest.signal.aborted, true);
  currentRequest.pending.reject(Object.assign(new Error("stopped"), { name: "AbortError" }));
  await second;
  assert.equal(chat.messages.value[1].content, "first partial");
  assert.equal(chat.messages.value[3].content, "second partial");
});

test("refresh cannot replace active stream placeholders and works again after stopping", async () => {
  const chat = createChat();
  chat.draft.value = "question";
  const sending = chat.sendMessage();
  const request = chat.requests[0];
  request.handlers.start({ type: "start", userMessageId: 1 });
  request.handlers.content({ type: "content", delta: "partial" });
  await chat.reloadSession();
  await chat.loadSession();
  try {
    assert.equal(chat.historyReads(), 0);
    assert.equal(chat.sessionReads(), 0);
    assert.equal(chat.messages.value.length, 2);
  } finally {
    chat.abortStream();
    request.pending.reject(Object.assign(new Error("stopped"), { name: "AbortError" }));
    await sending;
  }
  chat.setHistoryLoader(async () => [{ id: 1, role: "USER", content: "question" }]);
  await chat.reloadSession();
  assert.equal(chat.historyReads(), 1);
  assert.equal(chat.messages.value.length, 1);
});

test("refresh remains available after a stream failure", async () => {
  const chat = createChat();
  chat.draft.value = "question";
  const sending = chat.sendMessage();
  chat.requests[0].pending.reject(new Error("generation failed"));
  await sending;
  await chat.reloadSession();
  assert.equal(chat.historyReads(), 1);
  assert.equal(chat.sessionReads(), 1);
});

test("refresh requests do not overlap and submit waits for history refresh", async () => {
  const chat = createChat();
  const pendingHistory = deferred();
  chat.setHistoryLoader(() => pendingHistory.promise);
  const refreshing = chat.reloadSession();
  const repeated = chat.reloadSession();
  chat.draft.value = "question";
  const sending = chat.sendMessage();
  try {
    assert.equal(chat.historyReads(), 1);
    assert.equal(chat.sessionReads(), 1);
    assert.equal(chat.requests.length, 0);
  } finally {
    chat.requests.forEach(({ pending }) => pending.reject(new Error("test cleanup")));
    pendingHistory.resolve([]);
    await Promise.allSettled([refreshing, repeated, sending]);
  }
});

test("history starts with the latest page and prepends older messages without duplicates", async () => {
  const chat = createChat();
  chat.setHistoryLoader(async ({ beforeId }) => beforeId
    ? { items: [{ id: 1, role: "USER", content: "old" }, { id: 31, role: "USER", content: "stale duplicate" }], nextCursor: null, hasMore: false }
    : { items: [{ id: 31, role: "USER", content: "recent" }, { id: 32, role: "ASSISTANT", content: "recent answer" }], nextCursor: 31, hasMore: true });
  await chat.loadSession();
  assert.equal(chat.pageRequests[0].params.limit, 30);
  assert.equal(chat.pageRequests[0].params.beforeId, undefined);
  assert.equal(chat.historyCursor.value, 31);
  await chat.loadEarlierMessages();
  assert.equal(chat.pageRequests[1].params.beforeId, 31);
  assert.deepEqual(Array.from(chat.messages.value, ({ id }) => id), [1, 31, 32]);
  assert.equal(chat.messages.value[1].content, "recent");
  assert.equal(chat.hasMoreHistory.value, false);
  await chat.loadEarlierMessages();
  assert.equal(chat.historyReads(), 2);
  assert.equal(chat.fullListReads(), 0);
});

test("end merges the saved response while keeping older history and its cursor", async () => {
  const chat = createChat();
  chat.setHistoryLoader(async () => ({ items: [{ id: 31, role: "USER", content: "history" }], nextCursor: 31, hasMore: true }));
  await chat.loadSession();
  chat.draft.value = "question";
  const sending = chat.sendMessage();
  const request = chat.requests[0];
  request.handlers.start({ type: "start", userMessageId: 33 });
  request.handlers.content({ type: "content", delta: "partial" });
  const sources = [{ index: 1, snippet: "source" }];
  request.handlers.end({ type: "end", assistantMessageId: 34, fullContent: "complete", sources });
  request.pending.resolve();
  await sending;
  assert.equal(chat.historyReads(), 1);
  assert.equal(chat.fullListReads(), 0);
  assert.deepEqual(Array.from(chat.messages.value, ({ id }) => id), [31, 33, 34]);
  assert.equal(chat.messages.value[2].content, "complete");
  assert.equal(chat.messages.value[2].sources, sources);
  assert.equal(chat.historyCursor.value, 31);
  assert.equal(chat.hasMoreHistory.value, true);
});

test("refresh invalidates an older page response that arrives afterward", async () => {
  const chat = createChat();
  const older = deferred();
  chat.setHistoryLoader(async ({ beforeId }) => beforeId
    ? older.promise
    : { items: [{ id: 31, role: "USER", content: "initial" }], nextCursor: 31, hasMore: true });
  await chat.loadSession();
  const loadingOlder = chat.loadEarlierMessages();
  chat.setHistoryLoader(async () => ({ items: [{ id: 41, role: "USER", content: "fresh" }], nextCursor: 41, hasMore: true }));
  await chat.reloadSession();
  older.resolve({ items: [{ id: 1, role: "USER", content: "stale" }], nextCursor: null, hasMore: false });
  await loadingOlder;
  assert.deepEqual(Array.from(chat.messages.value, ({ id }) => id), [41]);
  assert.equal(chat.historyCursor.value, 41);
  assert.equal(chat.hasMoreHistory.value, true);
});

test("earlier history requests are paused during generation and cannot overlap", async () => {
  const chat = createChat();
  const older = deferred();
  chat.setHistoryLoader(async ({ beforeId }) => beforeId
    ? older.promise
    : { items: [{ id: 31, role: "USER", content: "initial" }], nextCursor: 31, hasMore: true });
  await chat.loadSession();
  chat.draft.value = "question";
  const sending = chat.sendMessage();
  await chat.loadEarlierMessages();
  assert.equal(chat.historyReads(), 1);
  chat.abortStream();
  chat.requests[0].pending.reject(Object.assign(new Error("stopped"), { name: "AbortError" }));
  await sending;
  const first = chat.loadEarlierMessages();
  const repeated = chat.loadEarlierMessages();
  await chat.sendMessage();
  assert.equal(chat.historyReads(), 2);
  assert.equal(chat.requests.length, 1);
  older.resolve({ items: [{ id: 1, role: "USER", content: "old" }], nextCursor: null, hasMore: false });
  await Promise.all([first, repeated]);
});

test("an older page failure preserves messages and permits retry", async () => {
  const chat = createChat();
  chat.setHistoryLoader(async () => ({ items: [{ id: 31, role: "USER", content: "initial" }], nextCursor: 31, hasMore: true }));
  await chat.loadSession();
  chat.setHistoryLoader(async () => { throw new Error("history unavailable"); });
  await chat.loadEarlierMessages();
  assert.equal(chat.messages.value[0].id, 31);
  assert.equal(chat.historyCursor.value, 31);
  assert.equal(chat.inlineError.value, "history unavailable");
  chat.setHistoryLoader(async () => ({ items: [{ id: 1, role: "USER", content: "old" }], nextCursor: null, hasMore: false }));
  await chat.loadEarlierMessages();
  assert.deepEqual(Array.from(chat.messages.value, ({ id }) => id), [1, 31]);
});

test("leaving the page ignores a pending history response", async () => {
  const chat = createChat();
  const history = deferred();
  chat.setHistoryLoader(() => history.promise);
  const loading = chat.loadSession();
  chat.unmount();
  history.resolve({ items: [{ id: 1, role: "USER", content: "late" }], nextCursor: null, hasMore: false });
  await loading;
  assert.equal(chat.messages.value.length, 0);
});

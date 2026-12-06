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
  const context = vm.createContext({
    AbortController, Date, Math, Number, Error, setTimeout, clearTimeout,
    ref: (value) => ({ value }),
    onBeforeUnmount() {},
    useRoute: () => ({ params: { sessionId: "1" } }),
    useRouter: () => ({ replace: async () => {} }),
    sessionsApi: { detail: async () => ({ id: 1 }) },
    messagesApi: {
      stream(sessionId, payload, handlers, signal) {
        const pending = deferred();
        requests.push({ sessionId, payload, handlers, signal, pending });
        return pending.promise;
      },
      async list() { historyReads += 1; return []; },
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
  vm.runInContext(`${script}\nglobalThis.chat = { sendMessage, abortStream, draft, messages, streaming, inlineError };`, context);
  return { ...context.chat, requests, notifications, errors, historyReads: () => historyReads };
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
  assert.equal(chat.historyReads(), 1);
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

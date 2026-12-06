import assert from "node:assert/strict";
import test from "node:test";

import { consumeSseStream } from "../src/utils/sse.js";

const encoder = new TextEncoder();
const start = { type: "start", userMessageId: 1 };
const content = { type: "content", delta: "你好，世界🌍" };
const end = { type: "end", assistantMessageId: 2, fullContent: content.delta, sources: [] };

function frame(payload, newline = "\n") {
  return `event: ${payload.type}${newline}data: ${JSON.stringify(payload)}${newline}${newline}`;
}

function makeResponse(chunks, { open = false } = {}) {
  let controller;
  let canceled = false;
  let closed = false;
  const body = new ReadableStream({
    start(streamController) {
      controller = streamController;
      for (const chunk of chunks) {
        controller.enqueue(typeof chunk === "string" ? encoder.encode(chunk) : chunk);
      }
      if (!open) {
        controller.close();
        closed = true;
      }
    },
    cancel() {
      canceled = true;
    },
  });
  return {
    response: new Response(body, { headers: { "content-type": "text/event-stream" } }),
    get canceled() {
      return canceled;
    },
    close() {
      if (!closed && !canceled) {
        controller.close();
        closed = true;
      }
    },
  };
}

function collectEvents() {
  const events = [];
  return {
    events,
    handlers: Object.fromEntries(["start", "content", "end", "error"].map((type) => [
      type,
      (payload) => events.push(payload),
    ])),
  };
}

async function within(promise, milliseconds = 500) {
  let timer;
  try {
    return await Promise.race([
      promise,
      new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error("SSE operation did not settle")), milliseconds);
      }),
    ]);
  } finally {
    clearTimeout(timer);
  }
}

test("dispatches the actual start/content/end payloads exactly once", async () => {
  const { response } = makeResponse([frame(start) + frame(content) + frame(end)]);
  const { events, handlers } = collectEvents();
  await consumeSseStream(response, handlers);
  assert.deepEqual(events, [start, content, end]);
  assert.equal(response.body.locked, false);
});

test("handles CRLF frames and UTF-8 characters split across every byte", async () => {
  const bytes = encoder.encode(frame(start, "\r\n") + frame(content, "\r\n") + frame(end, "\r\n"));
  const { response } = makeResponse(Array.from(bytes, (_, index) => bytes.slice(index, index + 1)));
  const { events, handlers } = collectEvents();
  await consumeSseStream(response, handlers);
  assert.deepEqual(events, [start, content, end]);
});

test("ignores heartbeat comments and supports mixed LF and CRLF frames", async () => {
  const { response } = makeResponse([": heartbeat\r\n\r\n" + frame(start) + frame(content, "\r\n") + frame(end)]);
  const { events, handlers } = collectEvents();
  await consumeSseStream(response, handlers);
  assert.deepEqual(events, [start, content, end]);
});

test("rejects EOF before end without manufacturing a successful end", async () => {
  const { response } = makeResponse([frame(start) + frame(content)]);
  const { events, handlers } = collectEvents();
  await assert.rejects(consumeSseStream(response, handlers), /中断|结束事件|end/i);
  assert.deepEqual(events, [start, content]);
  assert.equal(response.body.locked, false);
});

test("rejects an empty stream as interrupted", async () => {
  const { response } = makeResponse([]);
  await assert.rejects(consumeSseStream(response), /中断|结束事件|end/i);
  assert.equal(response.body.locked, false);
});

test("rejects server error events even without an error handler", async (t) => {
  const source = makeResponse([frame({ type: "error", message: "model unavailable" })], { open: true });
  t.after(() => source.close());
  await assert.rejects(within(consumeSseStream(source.response)), /model unavailable/);
  assert.equal(source.canceled, true);
  assert.equal(source.response.body.locked, false);
});

test("calls a supplied server error handler once and still rejects", async () => {
  const payload = { type: "error", message: "model failed" };
  const { response } = makeResponse([frame(payload)]);
  const { events, handlers } = collectEvents();
  await assert.rejects(consumeSseStream(response, handlers), /model failed/);
  assert.deepEqual(events, [payload]);
  assert.equal(response.body.locked, false);
});

test("rejects malformed JSON and cancels the unread response", async (t) => {
  const source = makeResponse(['event: content\ndata: {invalid json}\n\n'], { open: true });
  t.after(() => source.close());
  await assert.rejects(within(consumeSseStream(source.response)), /JSON|格式/);
  assert.equal(source.canceled, true);
  assert.equal(source.response.body.locked, false);
});

test("cancels and unlocks the response when a callback throws", async (t) => {
  const source = makeResponse([frame(start) + frame(content)], { open: true });
  t.after(() => source.close());
  const failure = new Error("callback failed");
  await assert.rejects(consumeSseStream(source.response, {
    content() {
      throw failure;
    },
  }), (error) => error === failure);
  assert.equal(source.canceled, true);
  assert.equal(source.response.body.locked, false);
});

test("finishes at the actual end event without waiting for the connection to close", async (t) => {
  const source = makeResponse([frame(start) + frame(content) + frame(end)], { open: true });
  t.after(() => source.close());
  const { events, handlers } = collectEvents();
  await within(consumeSseStream(source.response, handlers));
  assert.deepEqual(events, [start, content, end]);
  assert.equal(source.canceled, true);
  assert.equal(source.response.body.locked, false);
});

test("ignores repeated start events and data after the first end", async () => {
  const { response } = makeResponse([frame(start) + frame(start) + frame(content) + frame(end) + frame(end)]);
  const { events, handlers } = collectEvents();
  await consumeSseStream(response, handlers);
  assert.deepEqual(events, [start, content, end]);
});

test("abort cancels a pending read and releases its lock", async (t) => {
  const source = makeResponse([], { open: true });
  t.after(() => source.close());
  const controller = new AbortController();
  const pending = consumeSseStream(source.response, {}, controller.signal);
  controller.abort();
  await assert.rejects(within(pending), { name: "AbortError" });
  assert.equal(source.canceled, true);
  assert.equal(source.response.body.locked, false);
});

test("an already-aborted signal rejects before dispatching any event", async (t) => {
  const source = makeResponse([frame(start)], { open: true });
  t.after(() => source.close());
  const controller = new AbortController();
  controller.abort();
  const { events, handlers } = collectEvents();
  await assert.rejects(within(consumeSseStream(source.response, handlers, controller.signal)), { name: "AbortError" });
  assert.deepEqual(events, []);
  assert.equal(source.canceled, true);
  assert.equal(source.response.body.locked, false);
});

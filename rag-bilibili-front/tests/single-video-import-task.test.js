import assert from "node:assert/strict";
import test from "node:test";

import { createSingleVideoImportTask } from "../src/utils/single-video-import-task.js";

const form = { bvidOrUrl: "BV1DCfsBKExV", sessdata: "session-secret", biliJct: "csrf-secret", buvid3: "device-secret" };
const running = { id: 7, status: "RUNNING", items: [{ status: "RUNNING" }] };
const completed = { id: 7, status: "COMPLETED", items: [{ status: "SUCCEEDED", videoId: 3 }] };

function deferred() {
  let resolve;
  let reject;
  const promise = new Promise((resolvePromise, rejectPromise) => {
    resolve = resolvePromise;
    reject = rejectPromise;
  });
  return { promise, resolve, reject };
}

function setup(apiOverrides = {}) {
  const snapshots = [];
  const errors = [];
  const calls = { create: [], detail: [] };
  const timers = new Map();
  let nextTimer = 0;
  const api = {
    async create(payload) {
      calls.create.push(payload);
      return apiOverrides.create ? apiOverrides.create(payload) : running;
    },
    async detail(id) {
      calls.detail.push(id);
      return apiOverrides.detail ? apiOverrides.detail(id) : completed;
    },
  };
  const task = createSingleVideoImportTask({
    api,
    onChange(snapshot) { snapshots.push(snapshot); },
    onError(error) { errors.push(error); },
    schedule(callback, delay) {
      const id = nextTimer++;
      timers.set(id, { callback, delay });
      return id;
    },
    unschedule(id) { timers.delete(id); },
  });
  return {
    task, snapshots, errors, calls, timers,
    get latest() { return snapshots.at(-1); },
    async tick() {
      const [id, entry] = timers.entries().next().value;
      timers.delete(id);
      await entry.callback();
    },
  };
}

test("creates a one-item batch and exposes no credentials in state", async () => {
  const context = setup();
  assert.deepEqual(context.latest, { batch: null, submitting: false, polling: false, refreshing: false });
  assert.equal(await context.task.submit(form), running);
  assert.deepEqual(context.calls.create, [{
    inputs: [form.bvidOrUrl], sessdata: form.sessdata, biliJct: form.biliJct, buvid3: form.buvid3,
  }]);
  assert.deepEqual(context.latest, { batch: running, submitting: false, polling: true, refreshing: false });
  assert.equal(context.timers.size, 1);
  assert.equal(context.timers.values().next().value.delay, 2000);
  for (const snapshot of context.snapshots) {
    assert.deepEqual(Object.keys(snapshot).sort(), ["batch", "polling", "refreshing", "submitting"]);
    assert.doesNotMatch(JSON.stringify(snapshot), /session-secret|csrf-secret|device-secret/);
  }
  assert.notEqual(context.snapshots[0], context.latest);
});

test("polls without overlap and stops when a batch reaches a terminal state", async () => {
  let detailCount = 0;
  const context = setup({ detail: () => (++detailCount === 1 ? running : completed) });
  await context.task.submit(form);
  await context.tick();
  assert.deepEqual(context.calls.detail, [7]);
  assert.equal(context.timers.size, 1);
  await context.tick();
  assert.deepEqual(context.calls.detail, [7, 7]);
  assert.equal(context.latest.batch, completed);
  assert.equal(context.latest.polling, false);
  assert.equal(context.timers.size, 0);
});

test("does not poll a batch that is terminal at creation", async () => {
  const context = setup({ create: () => completed });
  await context.task.submit(form);
  assert.equal(context.latest.batch, completed);
  assert.equal(context.latest.polling, false);
  assert.equal(context.timers.size, 0);
});

test("waits for the current detail request before scheduling another poll", async () => {
  const request = deferred();
  const context = setup({ detail: () => request.promise });
  await context.task.submit(form);
  const pending = context.tick();
  assert.equal(context.timers.size, 0);
  assert.deepEqual(context.calls.detail, [7]);
  request.resolve(running);
  await pending;
  assert.equal(context.timers.size, 1);
  assert.deepEqual(context.calls.detail, [7]);
});

test("ignores duplicate submits during creation and while a batch is running", async () => {
  const request = deferred();
  const context = setup({ create: () => request.promise });
  const pending = context.task.submit(form);
  assert.equal(context.latest.submitting, true);
  assert.equal(await context.task.submit(form), null);
  request.resolve(running);
  await pending;
  assert.equal(await context.task.submit(form), null);
  context.task.stop();
  assert.equal(await context.task.submit(form), null);
  assert.equal(context.calls.create.length, 1);
  assert.deepEqual(context.errors, []);
});

test("clears the previous terminal result before starting a new create", async () => {
  let count = 0;
  const failure = new Error("create failed");
  const context = setup({ create: () => {
    if (++count === 1) return completed;
    throw failure;
  } });
  await context.task.submit(form);
  assert.equal(await context.task.submit(form), null);
  assert.deepEqual(context.latest, { batch: null, submitting: false, polling: false, refreshing: false });
  assert.deepEqual(context.errors, [failure]);
});

test("stop cancels even a timer with handle zero without canceling the server task", async () => {
  const context = setup();
  await context.task.submit(form);
  assert.equal(context.timers.has(0), true);
  context.task.stop();
  assert.equal(context.timers.size, 0);
  assert.equal(context.latest.batch, running);
  assert.equal(context.latest.polling, false);
  assert.deepEqual(context.calls.detail, []);
});

test("stop ignores a detail response already in flight", async () => {
  const request = deferred();
  const context = setup({ detail: () => request.promise });
  await context.task.submit(form);
  const pending = context.tick();
  context.task.stop();
  const snapshotCount = context.snapshots.length;
  request.resolve(completed);
  await pending;
  assert.equal(context.latest.batch, running);
  assert.equal(context.snapshots.length, snapshotCount);
  assert.equal(context.timers.size, 0);
});

test("polling errors stop polling and manual refresh can resume it", async () => {
  let count = 0;
  const failure = new Error("network failed");
  const context = setup({ detail: () => {
    if (++count === 1) throw failure;
    return running;
  } });
  await context.task.submit(form);
  await context.tick();
  assert.deepEqual(context.errors, [failure]);
  assert.equal(context.latest.polling, false);
  assert.equal(context.timers.size, 0);
  assert.equal(await context.task.refresh(), running);
  assert.equal(context.latest.polling, true);
  assert.equal(context.latest.refreshing, false);
  assert.equal(context.timers.size, 1);
});

test("manual refresh supersedes an older poll and prevents overlapping manual refreshes", async () => {
  const oldRequest = deferred();
  const newRequest = deferred();
  let count = 0;
  const context = setup({ detail: () => (++count === 1 ? oldRequest.promise : newRequest.promise) });
  await context.task.submit(form);
  const oldPoll = context.tick();
  const manual = context.task.refresh();
  assert.equal(context.latest.refreshing, true);
  assert.equal(await context.task.refresh(), null);
  newRequest.resolve(completed);
  assert.equal(await manual, completed);
  oldRequest.resolve(running);
  await oldPoll;
  assert.equal(context.latest.batch, completed);
  assert.equal(context.latest.refreshing, false);
  assert.equal(context.latest.polling, false);
  assert.equal(context.timers.size, 0);
});

test("stop during creation retains its result and waits for explicit refresh", async () => {
  const request = deferred();
  const context = setup({ create: () => request.promise, detail: () => running });
  const pending = context.task.submit(form);
  context.task.stop();
  assert.equal(context.latest.submitting, true);
  request.resolve(running);
  assert.equal(await pending, running);
  assert.equal(context.latest.batch, running);
  assert.equal(context.latest.polling, false);
  assert.equal(context.timers.size, 0);
  await context.task.refresh();
  assert.equal(context.latest.polling, true);
});

test("dispose ignores a late create and prevents further API calls", async () => {
  const request = deferred();
  const context = setup({ create: () => request.promise });
  const pending = context.task.submit(form);
  context.task.dispose();
  const snapshotCount = context.snapshots.length;
  request.resolve(running);
  assert.equal(await pending, null);
  assert.equal(await context.task.submit(form), null);
  assert.equal(await context.task.refresh(), null);
  assert.equal(context.snapshots.length, snapshotCount);
  assert.equal(context.latest.submitting, false);
  assert.equal(context.timers.size, 0);
  assert.equal(context.calls.create.length, 1);
  assert.deepEqual(context.calls.detail, []);
});

test("dispose ignores a late detail failure and removes the scheduled timer", async () => {
  const request = deferred();
  const context = setup({ detail: () => request.promise });
  await context.task.submit(form);
  const pending = context.tick();
  context.task.dispose();
  const snapshotCount = context.snapshots.length;
  request.reject(new Error("late network failure"));
  await pending;
  assert.equal(context.snapshots.length, snapshotCount);
  assert.deepEqual(context.errors, []);
  assert.equal(context.timers.size, 0);
  assert.equal(context.latest.polling, false);
});

test("dispose ignores a late creation error", async () => {
  const request = deferred();
  const context = setup({ create: () => request.promise });
  const pending = context.task.submit(form);
  context.task.dispose();
  const snapshotCount = context.snapshots.length;
  request.reject(new Error("late create failure"));
  assert.equal(await pending, null);
  assert.equal(context.snapshots.length, snapshotCount);
  assert.deepEqual(context.errors, []);
});

test("failed manual refresh stops querying and a subsequent refresh can finish the task", async () => {
  let count = 0;
  const failure = new Error("manual refresh failed");
  const context = setup({ detail: () => {
    if (++count === 1) throw failure;
    return completed;
  } });
  await context.task.submit(form);
  context.task.stop();
  assert.equal(await context.task.refresh(), null);
  assert.deepEqual(context.errors, [failure]);
  assert.equal(context.latest.refreshing, false);
  assert.equal(context.latest.polling, false);
  assert.equal(context.timers.size, 0);
  assert.equal(await context.task.refresh(), completed);
  assert.equal(context.latest.batch, completed);
  assert.equal(context.timers.size, 0);
});

test("refresh before creating a batch is a no-op", async () => {
  const context = setup();
  assert.equal(await context.task.refresh(), null);
  assert.deepEqual(context.calls.detail, []);
});

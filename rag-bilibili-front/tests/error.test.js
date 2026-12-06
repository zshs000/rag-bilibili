import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

import { ERROR_CODES, ERROR_MESSAGES } from "../src/constants/error-codes.js";

const source = readFileSync(new URL("../src/utils/error.js", import.meta.url), "utf8")
  .replace(/^import .*;\r?\n/gm, "")
  .replace(/^export /gm, "");
const notifications = [];
const { normalizeError, notifyError } = vm.runInNewContext(
  `${source}\n({ normalizeError, notifyError });`,
  { ERROR_CODES, ERROR_MESSAGES, ElMessage: { error: (message) => notifications.push(message) } },
);

test("SSE 断流原因保留在提示中", () => {
  const error = new Error("流式回答已中断，未收到 end 结束事件。");
  const normalized = notifyError(error);
  assert.equal(normalized.code, ERROR_CODES.SYSTEM_ERROR);
  assert.equal(normalized.message, error.message);
  assert.equal(notifications.at(-1), error.message);
  assert.equal(normalized.detail, error);
});

test("后端响应消息优先于本地错误和错误码文案", () => {
  const normalized = normalizeError({
    response: { status: 500, data: { code: ERROR_CODES.PARAM_ERROR, message: "消息最多 2000 字符。" } },
    message: "Request failed with status code 500",
  });
  assert.equal(normalized.code, ERROR_CODES.PARAM_ERROR);
  assert.equal(normalized.message, "消息最多 2000 字符。");
});

test("明确的业务错误码仍使用友好文案", () => {
  const normalized = normalizeError({
    response: { status: 500, data: { code: ERROR_CODES.NOT_LOGGED_IN } },
    message: "Request failed with status code 500",
  });
  assert.equal(normalized.code, ERROR_CODES.NOT_LOGGED_IN);
  assert.equal(normalized.message, ERROR_MESSAGES[ERROR_CODES.NOT_LOGGED_IN]);
});

test("明确的 HTTP 状态码保留默认错误文案", () => {
  const normalized = normalizeError({ response: { status: 500 }, message: "Request failed with status code 500" });
  assert.equal(normalized.message, ERROR_MESSAGES[ERROR_CODES.SYSTEM_ERROR]);
});

test("已归一化错误保持不变，空错误使用默认文案", () => {
  const normalized = { normalized: true, code: 4003, message: "RAG 当前不可用。" };
  assert.equal(normalizeError(normalized), normalized);
  assert.equal(normalizeError(null).message, ERROR_MESSAGES[ERROR_CODES.SYSTEM_ERROR]);
});

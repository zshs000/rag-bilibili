export async function consumeSseStream(response, handlers = {}, signal) {
  if (!response.ok) {
    throw new Error(`SSE 请求失败: ${response.status}`);
  }
  if (!response.body) {
    throw new Error("当前浏览器不支持流式响应读取。");
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder("utf-8", { fatal: true });
  let buffer = "";
  let eventName = "message";
  let dataLines = [];
  let started = false;
  let ended = false;
  let streamFinished = false;
  let cancelPromise;
  let abortError;

  const cancelReader = (reason) => {
    cancelPromise ||= reader.cancel(reason).catch(() => {});
    return cancelPromise;
  };
  const onAbort = () => {
    abortError = signal.reason?.name === "AbortError"
      ? signal.reason
      : new DOMException("流式响应已取消。", "AbortError");
    void cancelReader(abortError);
  };
  const throwIfAborted = () => {
    if (abortError) throw abortError;
  };

  async function dispatchEvent() {
    const explicitEvent = eventName;
    const lines = dataLines;
    eventName = "message";
    dataLines = [];
    if (!lines.length) return;

    let payload;
    try {
      payload = JSON.parse(lines.join("\n"));
    } catch (cause) {
      throw new Error("SSE 数据不是有效的 JSON。", { cause });
    }
    if (!payload || typeof payload !== "object" || Array.isArray(payload)) {
      throw new Error("SSE 事件格式无效。");
    }

    const type = payload.type || explicitEvent;
    if (explicitEvent !== "message" && payload.type && payload.type !== explicitEvent) {
      throw new Error("SSE 事件类型与数据不一致。");
    }
    if (!["start", "content", "end", "error"].includes(type)) {
      throw new Error(`无法识别 SSE 事件: ${type}`);
    }

    throwIfAborted();
    const handler = handlers[type] || handlers.message;
    if (type === "error") {
      if (handler) await handler(payload);
      throw new Error(payload.message || "流式回答出现异常。");
    }
    if (type === "start") {
      if (started) return;
      started = true;
    } else if (!started) {
      throw new Error("SSE 事件顺序无效：缺少 start 事件。");
    }
    if (type === "end") ended = true;
    if (handler) await handler(payload);
    throwIfAborted();
  }

  async function consumeLine(line) {
    if (!line) {
      await dispatchEvent();
      return;
    }
    if (line.startsWith(":")) return;
    const colon = line.indexOf(":");
    const field = colon < 0 ? line : line.slice(0, colon);
    let value = colon < 0 ? "" : line.slice(colon + 1);
    if (value.startsWith(" ")) value = value.slice(1);
    if (field === "event") eventName = value;
    if (field === "data") dataLines.push(value);
  }

  async function consumeBuffer(atEof = false) {
    while (!ended) {
      const lineEnd = buffer.search(/[\r\n]/);
      if (lineEnd < 0) break;
      // 等待下一块，以区分跨块的 CRLF 与单独的 CR。
      if (!atEof && buffer[lineEnd] === "\r" && lineEnd === buffer.length - 1) break;
      const line = buffer.slice(0, lineEnd);
      const newlineLength = buffer[lineEnd] === "\r" && buffer[lineEnd + 1] === "\n" ? 2 : 1;
      buffer = buffer.slice(lineEnd + newlineLength);
      await consumeLine(line);
    }
    if (atEof && !ended) {
      if (buffer) await consumeLine(buffer);
      buffer = "";
      await dispatchEvent();
    }
  }

  signal?.addEventListener("abort", onAbort, { once: true });
  try {
    if (signal?.aborted) onAbort();
    throwIfAborted();
    while (!ended) {
      const { done, value } = await reader.read();
      throwIfAborted();
      if (done) {
        streamFinished = true;
        buffer += decoder.decode();
        await consumeBuffer(true);
        if (!ended) throw new Error("流式回答已中断，未收到 end 结束事件。");
        break;
      }
      buffer += decoder.decode(value, { stream: true });
      await consumeBuffer();
    }
  } finally {
    signal?.removeEventListener("abort", onAbort);
    try {
      if (!streamFinished) await cancelReader(abortError);
    } finally {
      reader.releaseLock();
    }
  }
}

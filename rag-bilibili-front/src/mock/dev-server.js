import { ERROR_CODES } from "../constants/error-codes.js";

const DB_KEY = "rag-bilibili-dev-db";

function nowString() {
  const now = new Date();
  const pad = (value) => String(value).padStart(2, "0");
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())} ${pad(now.getHours())}:${pad(now.getMinutes())}:${pad(now.getSeconds())}`;
}

function createError(code, message) {
  return {
    normalized: true,
    code,
    message,
    detail: {
      code,
      message,
    },
  };
}

function extractBvid(input) {
  const matched = String(input || "").match(/BV[a-zA-Z0-9]+/);
  return matched ? matched[0] : "";
}

function defaultDatabase() {
  const createTime = nowString();
  return {
    nextVideoId: 4,
    nextImportBatchId: 1,
    nextSessionId: 3,
    nextMessageId: 7,
    videos: [
      {
        id: 1,
        bvid: "BV1DCfsBKExV",
        title: "Spring AI Alibaba 入门与 RAG 基础",
        description: "介绍字幕读取、分片、向量化、过滤条件以及基础问答链路。",
        chunkCount: 48,
        importTime: createTime,
        status: "SUCCESS",
        failReason: null,
      },
      {
        id: 2,
        bvid: "BV1sa4y1K7un",
        title: "DashVector 检索过滤实践",
        description: "围绕 user_id、bvid 过滤检索与删除联动的实现思路。",
        chunkCount: 36,
        importTime: createTime,
        status: "SUCCESS",
        failReason: null,
      },
      {
        id: 3,
        bvid: "BV1qA411M7zk",
        title: "多轮问答与 SSE 流式返回",
        description: "演示 start/content/end 事件驱动的流式聊天体验。",
        chunkCount: 29,
        importTime: createTime,
        status: "SUCCESS",
        failReason: null,
      },
    ],
    importBatches: [],
    sessions: [
      {
        id: 1,
        sessionType: "SINGLE_VIDEO",
        videoId: 1,
        videoTitle: "Spring AI Alibaba 入门与 RAG 基础",
        createTime,
      },
      {
        id: 2,
        sessionType: "ALL_VIDEOS",
        videoId: null,
        videoTitle: null,
        createTime,
      },
    ],
    messages: {
      1: [
        {
          id: 1,
          role: "USER",
          content: "这个视频讲了什么？",
          createTime,
        },
        {
          id: 2,
          role: "ASSISTANT",
          content: "它主要讲了如何用 Spring AI Alibaba 读取 B 站字幕、切分文本并写入向量库，再围绕这些内容构建问答能力。[1]",
          createTime,
          sources: [mockSource()],
        },
      ],
      2: [
        {
          id: 3,
          role: "USER",
          content: "删除视频时需要清理哪些数据？",
          createTime,
        },
        {
          id: 4,
          role: "ASSISTANT",
          content: "需要删除视频主记录、分片记录、向量映射、DashVector 中对应的向量，以及相关单视频会话。",
          createTime,
        },
      ],
    },
  };
}

function readDatabase() {
  const raw = localStorage.getItem(DB_KEY);
  if (!raw) {
    const seeded = defaultDatabase();
    writeDatabase(seeded);
    return seeded;
  }

  try {
    const parsed = JSON.parse(raw);
    parsed.nextImportBatchId ||= 1;
    parsed.importBatches ||= [];
    return parsed;
  } catch {
    const seeded = defaultDatabase();
    writeDatabase(seeded);
    return seeded;
  }
}

function writeDatabase(db) {
  localStorage.setItem(DB_KEY, JSON.stringify(db));
}

function delay(ms = 220) {
  return new Promise((resolve) => {
    window.setTimeout(resolve, ms);
  });
}

function mockBilibiliVideoPage(sourceId, page = 1, pageSize = 20, total = 26, favorite = false) {
  const start = (page - 1) * pageSize;
  const count = Math.max(0, Math.min(pageSize, total - start));
  const topics = [
    "Spring Cloud 微服务实战", "RAG 检索与向量数据库", "Redis 分布式锁", "MySQL 索引优化",
    "Java 并发编程", "Spring AI Alibaba 入门", "消息队列可靠性", "后端项目面试复盘",
  ];
  const items = Array.from({ length: count }, (_, index) => {
    const position = start + index;
    const unavailable = favorite && position === 3;
    return {
      bvid: `BV1MOCK${String(sourceId + position).padStart(6, "0")}`,
      title: unavailable ? "已失效视频" : `${topics[position % topics.length]} · 第 ${position + 1} 期`,
      coverUrl: `https://picsum.photos/seed/rag-bilibili-${sourceId}-${position}/480/270`,
      durationSeconds: 180 + position * 73,
      ownerMid: 100000 + (position % 5),
      ownerName: ["后端研究所", "AI 工程实践", "Java 技术栈", "架构成长记", "开源课堂"][position % 5],
      publishTime: 1754006400 - position * 86400,
      unavailable,
    };
  });
  return { page, pageSize, total, hasMore: page * pageSize < total, items };
}

function refreshMockBatch(batch) {
  const count = (status) => batch.items.filter((item) => item.status === status).length;
  batch.totalCount = batch.items.length;
  batch.queuedCount = count("QUEUED");
  batch.runningCount = count("RUNNING");
  batch.succeededCount = count("SUCCEEDED");
  batch.skippedCount = count("SKIPPED");
  batch.failedCount = count("FAILED");
  batch.updateTime = nowString();
  if (batch.queuedCount || batch.runningCount) {
    batch.status = "RUNNING";
    batch.finishTime = null;
  } else {
    batch.status = batch.failedCount ? "PARTIAL_FAILED" : "COMPLETED";
    batch.finishTime = nowString();
    if (batch.status === "COMPLETED") batch.credentialsExpireAt = null;
  }
  return batch;
}

function advanceMockBatch(db, batch) {
  const nextItems = batch.items.filter((item) => item.status === "QUEUED").slice(0, 2);
  nextItems.forEach((item) => {
    item.startTime = nowString();
    if (!item.bvid) {
      item.status = "FAILED";
      item.failReason = "无法解析 BV 号";
    } else {
      item.status = "SUCCEEDED";
      item.failReason = null;
      let video = db.videos.find((candidate) => candidate.bvid === item.bvid);
      if (!video) {
        video = {
          id: db.nextVideoId++,
          bvid: item.bvid,
          title: `开发模式视频 ${item.bvid}`,
          description: "由批量导入开发模式生成。",
          chunkCount: 32,
          importTime: nowString(),
          status: "SUCCESS",
          failReason: null,
        };
        db.videos.unshift(video);
      }
      item.videoId = video.id;
    }
    item.finishTime = nowString();
  });
  return refreshMockBatch(batch);
}

function batchResponse(batch) {
  const { credentialsExpireAt, ...response } = batch;
  return JSON.parse(JSON.stringify(response));
}

function batchSummary(batch) {
  return { ...batchResponse(batch), items: [] };
}

function batchItemId(batchId, index) {
  return batchId * 1000 + index + 1;
}

function cursorPage(items, { limit = 30, beforeId } = {}, ascending = false) {
  const pageLimit = Number(limit);
  const cursor = beforeId == null ? null : Number(beforeId);
  if (!Number.isInteger(pageLimit) || pageLimit < 1 || pageLimit > 100 ||
      (cursor != null && (!Number.isSafeInteger(cursor) || cursor <= 0))) {
    throw createError(ERROR_CODES.PARAM_ERROR, "分页参数错误。");
  }
  const candidates = items
    .filter((item) => cursor == null || item.id < cursor)
    .sort((left, right) => right.id - left.id);
  const pageItems = candidates.slice(0, pageLimit);
  const hasMore = candidates.length > pageLimit;
  const nextCursor = hasMore ? pageItems[pageItems.length - 1].id : null;
  return { items: ascending ? pageItems.reverse() : pageItems, nextCursor, hasMore };
}

function pageQuery(params = {}) {
  const query = String(params.q || "").trim();
  if (query.length > 100) {
    throw createError(ERROR_CODES.PARAM_ERROR, "关键词最多 100 字符。");
  }
  return query.toLowerCase();
}

function buildAssistantReply(session, prompt) {
  const baseReply =
    session.sessionType === "SINGLE_VIDEO"
      ? "当前会话限定在单视频范围内，系统会按照 user_id 和 bvid 过滤相关字幕分片，再结合上下文组织回答。"
      : "当前会话限定在全部视频范围内，系统会按 user_id 检索当前用户导入的全部视频内容，再汇总生成答案。";

  return `${baseReply} [1] 你刚刚的问题是“${prompt}”。在开发模式下，这段回复来自前端本地 mock SSE 流。`;
}

function mockSource() {
  return {
    index: 1,
    bvid: "BV1iH3763Ezm",
    videoTitle: "开发模式字幕来源",
    pageNumber: 1,
    startTimeMs: 130000,
    endTimeMs: 156000,
    snippet: "这是用于验证回答来源卡片和时间跳转的字幕片段。",
    jumpUrl: "https://www.bilibili.com/video/BV1iH3763Ezm/?p=1&t=127.5",
  };
}

export const devServer = {
  async listBilibiliFavoriteFolders() {
    await delay();
    return [
      { id: 1001, title: "默认收藏夹", mediaCount: 26, privateFolder: false },
      { id: 1002, title: "后端与 AI", mediaCount: 8, privateFolder: true },
    ];
  },

  async listBilibiliFavoriteVideos(folderId, payload) {
    await delay();
    return mockBilibiliVideoPage(Number(folderId), payload.page, payload.pageSize, 26, true);
  },

  async listBilibiliUpVideos(payload) {
    await delay();
    return mockBilibiliVideoPage(2001, payload.page, payload.pageSize, 37, false);
  },

  async importVideo(payload) {
    await delay();
    const db = readDatabase();
    const bvid = extractBvid(payload.bvidOrUrl);

    if (!bvid) {
      throw createError(ERROR_CODES.BVID_PARSE_ERROR, "无法从输入内容中解析 BV 号。");
    }

    if (db.videos.some((item) => item.bvid === bvid)) {
      throw createError(ERROR_CODES.VIDEO_ALREADY_EXISTS, "该视频已存在，请先删除后再导入。");
    }

    const video = {
      id: db.nextVideoId++,
      bvid,
      title: `开发模式视频 ${bvid}`,
      description: "该记录由前端本地开发模式生成，用于测试导入、会话和问答流程。",
      chunkCount: 24 + Math.floor(Math.random() * 24),
      importTime: nowString(),
      status: "SUCCESS",
      failReason: null,
    };

    db.videos.unshift(video);
    writeDatabase(db);
    return video;
  },

  async createVideoImportBatch(payload) {
    await delay();
    const db = readDatabase();
    const seen = new Set();
    const createTime = nowString();
    const batchId = db.nextImportBatchId++;
    const batch = {
      id: batchId,
      status: "RUNNING",
      credentialsExpireAt: Date.now() + 30 * 60 * 1000,
      createTime,
      updateTime: createTime,
      finishTime: null,
      items: payload.inputs.map((input, index) => {
        const bvid = extractBvid(input);
        const duplicate = bvid && seen.has(bvid);
        const existing = bvid && db.videos.some((video) => video.bvid === bvid);
        if (bvid) seen.add(bvid);
        const status = !bvid ? "FAILED" : duplicate || existing ? "SKIPPED" : "QUEUED";
        return {
          id: batchItemId(batchId, index),
          originalInput: input,
          bvid: bvid || null,
          status,
          failReason: !bvid ? "无法解析 BV 号" : duplicate ? "批次内重复" : existing ? "视频已导入" : null,
          retryCount: 0,
          videoId: null,
          createTime,
          startTime: null,
          finishTime: status === "QUEUED" ? null : createTime,
        };
      }),
    };
    refreshMockBatch(batch);
    if (!batch.queuedCount && !batch.runningCount) batch.credentialsExpireAt = null;
    db.importBatches.unshift(batch);
    writeDatabase(db);
    return batchResponse(batch);
  },

  async listVideoImportBatches() {
    await delay();
    const db = readDatabase();
    return db.importBatches.slice(0, 20).map(batchSummary);
  },

  async getVideoImportBatch(id) {
    await delay();
    const db = readDatabase();
    const batch = db.importBatches.find((candidate) => candidate.id === Number(id));
    if (!batch) throw createError(2006, "导入批次不存在。");
    if (batch.status === "RUNNING") advanceMockBatch(db, batch);
    writeDatabase(db);
    return batchResponse(batch);
  },

  async retryFailedVideoImports(id, credentials) {
    await delay();
    const db = readDatabase();
    const batch = db.importBatches.find((candidate) => candidate.id === Number(id));
    if (!batch) throw createError(2006, "导入批次不存在。");
    if (!batch.failedCount) return batchResponse(batch);
    if (credentials) {
      if (![credentials.sessdata, credentials.biliJct, credentials.buvid3].every((value) => typeof value === "string" && value.trim())) {
        throw createError(ERROR_CODES.PARAM_ERROR, "请完整填写 3 个凭证字段后重试。");
      }
      batch.credentialsExpireAt = Date.now() + 30 * 60 * 1000;
    } else if (!(batch.credentialsExpireAt > Date.now())) {
      throw createError(2012, "导入凭证已过期，请重新填写 B站凭证后重试");
    }
    batch.items.filter((item) => item.status === "FAILED").forEach((item) => {
      item.status = "QUEUED";
      item.failReason = null;
      item.retryCount += 1;
      item.startTime = null;
      item.finishTime = null;
    });
    refreshMockBatch(batch);
    writeDatabase(db);
    return batchResponse(batch);
  },

  async listVideos() {
    await delay();
    const db = readDatabase();
    return [...db.videos];
  },

  async pageVideos(params = {}) {
    await delay();
    const query = pageQuery(params);
    if (params.status && !["IMPORTING", "SUCCESS", "FAILED"].includes(params.status)) {
      throw createError(ERROR_CODES.PARAM_ERROR, "视频状态错误。");
    }
    const db = readDatabase();
    const videos = db.videos.filter((video) =>
      (!params.status || video.status === params.status) &&
      (!query || `${video.title || ""}\n${video.bvid || ""}`.toLowerCase().includes(query))
    );
    return cursorPage(videos, params);
  },

  async getVideo(id) {
    await delay();
    const db = readDatabase();
    const video = db.videos.find((item) => item.id === Number(id));
    if (!video) {
      throw createError(ERROR_CODES.VIDEO_NOT_FOUND, "视频不存在或已被删除。");
    }
    return video;
  },

  async removeVideo(id) {
    await delay();
    const db = readDatabase();
    const targetId = Number(id);
    const exists = db.videos.some((item) => item.id === targetId);
    if (!exists) {
      throw createError(ERROR_CODES.VIDEO_NOT_FOUND, "视频不存在或已被删除。");
    }

    db.videos = db.videos.filter((item) => item.id !== targetId);
    const removedSessionIds = db.sessions.filter((item) => item.videoId === targetId).map((item) => item.id);
    db.sessions = db.sessions.filter((item) => item.videoId !== targetId);
    removedSessionIds.forEach((sessionId) => {
      delete db.messages[sessionId];
    });
    writeDatabase(db);
    return null;
  },

  async listSessions() {
    await delay();
    const db = readDatabase();
    return [...db.sessions];
  },

  async pageSessions(params = {}) {
    await delay();
    const query = pageQuery(params);
    const db = readDatabase();
    const sessions = db.sessions.filter((session) =>
      !query || (session.videoTitle || "全部视频知识库").toLowerCase().includes(query)
    );
    return cursorPage(sessions, params);
  },

  async createSession(payload) {
    await delay();
    const db = readDatabase();

    if (payload.sessionType !== "SINGLE_VIDEO" && payload.sessionType !== "ALL_VIDEOS") {
      throw createError(ERROR_CODES.SESSION_TYPE_ERROR, "会话类型不合法，请重新创建会话。");
    }

    let videoTitle = null;
    let videoId = null;

    if (payload.sessionType === "SINGLE_VIDEO") {
      if (!payload.videoId) {
        throw createError(ERROR_CODES.PARAM_ERROR, "单视频对话必须选择目标视频。");
      }
      const video = db.videos.find((item) => item.id === Number(payload.videoId));
      if (!video) {
        throw createError(ERROR_CODES.VIDEO_NOT_FOUND, "目标视频不存在。");
      }
      videoId = video.id;
      videoTitle = video.title;
    }

    const session = {
      id: db.nextSessionId++,
      sessionType: payload.sessionType,
      videoId,
      videoTitle,
      createTime: nowString(),
    };

    db.sessions.unshift(session);
    db.messages[session.id] = [];
    writeDatabase(db);
    return session;
  },

  async getSession(id) {
    await delay();
    const db = readDatabase();
    const session = db.sessions.find((item) => item.id === Number(id));
    if (!session) {
      throw createError(ERROR_CODES.SESSION_NOT_FOUND, "会话不存在或已被删除。");
    }
    return session;
  },

  async removeSession(id) {
    await delay();
    const db = readDatabase();
    const targetId = Number(id);
    const exists = db.sessions.some((item) => item.id === targetId);
    if (!exists) {
      throw createError(ERROR_CODES.SESSION_NOT_FOUND, "会话不存在或已被删除。");
    }
    db.sessions = db.sessions.filter((item) => item.id !== targetId);
    delete db.messages[targetId];
    writeDatabase(db);
    return null;
  },

  async listMessages(sessionId) {
    await delay();
    const db = readDatabase();
    const session = db.sessions.find((item) => item.id === Number(sessionId));
    if (!session) {
      throw createError(ERROR_CODES.SESSION_NOT_FOUND, "会话不存在或已被删除。");
    }
    return [...(db.messages[sessionId] || [])];
  },

  async pageMessages(sessionId, params = {}) {
    await delay();
    const db = readDatabase();
    if (!db.sessions.some((session) => session.id === Number(sessionId))) {
      throw createError(ERROR_CODES.SESSION_NOT_FOUND, "会话不存在或已被删除。");
    }
    return cursorPage(db.messages[sessionId] || [], params, true);
  },

  async streamMessage(sessionId, payload, handlers = {}, signal) {
    const db = readDatabase();
    const session = db.sessions.find((item) => item.id === Number(sessionId));
    if (!session) {
      throw createError(ERROR_CODES.SESSION_NOT_FOUND, "会话不存在或已被删除。");
    }
    if (!payload.content) {
      throw createError(ERROR_CODES.PARAM_ERROR, "消息内容不能为空。");
    }

    const userMessage = {
      id: db.nextMessageId++,
      role: "USER",
      content: payload.content,
      createTime: nowString(),
    };
    db.messages[session.id] = [...(db.messages[session.id] || []), userMessage];
    writeDatabase(db);

    if (handlers.start) {
      await handlers.start({
        type: "start",
        userMessageId: userMessage.id,
      });
    }

    const fullReply = buildAssistantReply(session, payload.content);
    const chunks = fullReply.match(/.{1,9}/g) || [fullReply];
    let built = "";

    for (const chunk of chunks) {
      if (signal?.aborted) {
        const abortError = new Error("已取消流式响应");
        abortError.name = "AbortError";
        throw abortError;
      }
      built += chunk;
      await delay(120);
      if (handlers.content) {
        await handlers.content({
          type: "content",
          delta: chunk,
        });
      }
    }

    const latestDb = readDatabase();
    const assistantMessage = {
      id: latestDb.nextMessageId++,
      role: "ASSISTANT",
      content: built,
      createTime: nowString(),
      sources: [mockSource()],
    };
    latestDb.messages[session.id] = [...(latestDb.messages[session.id] || []), assistantMessage];
    writeDatabase(latestDb);

    if (handlers.end) {
      await handlers.end({
        type: "end",
        userMessageId: userMessage.id,
        assistantMessageId: assistantMessage.id,
        fullContent: built,
        sources: assistantMessage.sources,
      });
    }
  },
};

# API 接口文档

## 基础约定

- 后端地址：`http://localhost:8080`
- 前端 API 前缀：`/api`
- 认证方式：`Authorization: Bearer <token>`
- 响应格式：`{ "code": 200, "message": "success", "data": {} }`

## 错误码

| code | 含义 |
|------|------|
| 200 | 成功 |
| 400 | 参数错误 |
| 500 | 系统错误 |
| 1001 | 用户不存在 |
| 1002 | 用户已存在 |
| 1003 | 密码错误 |
| 1004 | 未登录 |
| 1005 | 注册已关闭 |
| 1006 | 操作过于频繁 |
| 2001 | 视频不存在 |
| 2002 | 视频已存在 |
| 2003 | 视频导入失败 |
| 2004 | 视频无字幕 |
| 2005 | BV 号解析失败 |
| 2006 | 导入批次不存在 |
| 2007 | 批量导入数量超限 |
| 2008 | 批量导入凭证加密配置无效 |
| 2009 | B站来源请求失败 |
| 2010 | B站登录凭证无效 |
| 2011 | B站请求被风控限制 |
| 2012 | 导入凭证已过期，请重新填写 B站凭证后重试 |
| 3001 | 会话不存在 |
| 3002 | 会话类型错误 |
| 4001 | 向量删除失败 |
| 4002 | 向量写入失败 |
| 4003 | RAG 服务暂不可用（未配置、被禁用或依赖初始化失败） |

---

## 认证接口

### 注册

```
POST /api/auth/register
```

请求体：
```json
{
  "username": "test_user",
  "password": "test123"
}
```

响应 data：`UserResponse`

### 登录

```
POST /api/auth/login
```

请求体：
```json
{
  "username": "test_user",
  "password": "test123"
}
```

响应 data：`UserResponse`（包含 `token`）

### 登出

```
POST /api/auth/logout
```

需要登录。响应 data：`null`

### 获取当前用户

```
GET /api/auth/current
```

需要登录。响应 data：`UserResponse`

---

## 视频接口

### 导入视频

```
POST /api/videos
```

需要登录。

请求体：
```json
{
  "bvidOrUrl": "BV1DCfsBKExV",
  "sessdata": "xxx",
  "biliJct": "xxx",
  "buvid3": "xxx"
}
```

响应 data：`VideoResponse`

RAG 不可用时返回业务错误 `4003`，且不会创建视频或分片数据。

字幕读取遇到 B站凭证失效时返回 `2010`，风控限制（上游 `-412` 或 HTTP `412`）返回 `2011`，其他上游 HTTP 或业务错误返回 `2009`。错误消息保留上游业务码或 HTTP 状态及说明，立即结束导入，不作为无字幕触发页面探测和重试。

此同步接口保留兼容。网页单视频导入使用下方批量任务接口，传入一个 `inputs` 元素，提交后查询批次详情显示进度；关闭页面只停止查询，后台任务继续执行。

### 获取视频列表

```
GET /api/videos
```

需要登录。响应 data：`VideoResponse[]`

### 分页获取视频

```http
GET /api/videos/page?limit=30&beforeId=100&q=关键词&status=SUCCESS
```

需要登录。`limit` 默认 30，范围 1～100；`beforeId` 为可选正整数游标；`q` 为可选标题或 BV 号关键词，最多 100 字符；`status` 可选 `IMPORTING` / `SUCCESS` / `FAILED`。非法参数返回 `400`。

响应 data 为 `CursorPage<VideoResponse>`：`{"items":[],"nextCursor":null,"hasMore":false}`。按视频 ID 倒序返回，后续页仅返回 ID 小于 `beforeId` 的记录。存在后续页时 `nextCursor` 为本页最小 ID，否则为 `null`。原视频列表接口保留兼容，前端列表与视频选择器使用分页接口。

### 获取视频详情

```
GET /api/videos/{id}
```

需要登录。响应 data：`VideoResponse`

### 删除视频

```
DELETE /api/videos/{id}
```

需要登录。响应 data：`null`

视频为 `IMPORTING` 时返回 `2003`，提示等待导入完成后删除；不存在或不属于当前用户时返回 `2001`。数据库删除成功后，向量删除失败会由持久化清理任务重试，接口仍返回成功。

### 创建批量导入任务

```http
POST /api/video-import-batches
```

需要登录。`inputs` 接收 1～50 个非空的视频链接或 BV 号。批内重复、当前用户已导入或正在导入的视频会创建为 `SKIPPED` 明细，不会导致整批失败。Cookie 仅用于本批次后台导入，不会出现在响应中。服务端将凭证加密暂存 30 分钟，批次成功完成或创建时没有可执行项则立即清除；其他状态的密文到期后由每分钟运行的清理任务擦除。后台开始处理每条明细前检查凭证有效期，到期明细标为 `FAILED`，提示重新填写凭证；已开始的明细继续完成。

请求体：

```json
{
  "inputs": [
    "BV1DCfsBKExV",
    "https://www.bilibili.com/video/BV1iH3763Ezm"
  ],
  "sessdata": "xxx",
  "biliJct": "xxx",
  "buvid3": "xxx"
}
```

响应 data：`VideoImportBatchResponse`。

后台字幕读取遇到上游 HTTP 或业务错误时，对应明细标为 `FAILED`，`failReason` 保留业务码或 HTTP 状态及说明；创建请求仍返回批次。

可能的业务错误：

- `2007`：非空输入超过 50 个。
- `2008`：服务端未正确配置批量导入凭证加密密钥。
- `4003`：RAG 配置不完整、被 `RAG_ENABLED=false` 禁用，或向量服务初始化失败；不会创建批次。

### 获取最近导入批次

```http
GET /api/video-import-batches
```

需要登录。响应 data：当前用户最近 20 个 `VideoImportBatchResponse[]`，按创建时间倒序返回；列表响应中的 `items` 为空数组。

### 获取导入批次详情

```http
GET /api/video-import-batches/{id}
```

需要登录。响应 data：包含明细的 `VideoImportBatchResponse`。批次不存在或不属于当前用户时均返回 `2006`，不泄露其他用户数据。

### 重试批次失败项

```http
POST /api/video-import-batches/{id}/retry-failed
```

需要登录。仅将该批次的 `FAILED` 明细重新置为 `QUEUED` 并唤醒后台处理，不复制成功或已跳过项。未到期的批次可不传请求体，继续使用暂存凭证。可选请求体必须包含完整的三项 Cookie，提供后替换本批凭证，并重新计时 30 分钟：

```json
{ "sessdata": "xxx", "biliJct": "xxx", "buvid3": "xxx" }
```

响应 data：更新后的 `VideoImportBatchResponse`。批次不存在或不属于当前用户时返回 `2006`；存在失败项但暂存凭证已到期或被清除，且请求未提供新凭证时返回 `2012`（导入凭证已过期，请重新填写 B站凭证后重试），失败项保持原状态。请求体凭证不完整返回 `400`，加密密钥无效返回 `2008`。没有失败项时返回当前批次，不重新保存凭证。

### 获取当前账号收藏夹

```http
POST /api/bilibili-sources/favorite-folders
```

需要应用登录。请求体必须包含有效的 B站三项 Cookie；凭证仅用于本次请求，不持久化、不返回。

```json
{ "sessdata": "xxx", "biliJct": "xxx", "buvid3": "xxx" }
```

响应 data：

```json
[{ "id": 2438609241, "title": "默认收藏夹", "mediaCount": 170, "privateFolder": false }]
```

### 获取收藏夹视频

```http
POST /api/bilibili-sources/favorite-folders/{folderId}/videos
```

需要应用登录。`folderId` 必须大于 0；`page` 从 1 开始，默认 1；`pageSize` 默认 20，范围 1～20。

```json
{
  "page": 1,
  "pageSize": 20,
  "sessdata": "xxx",
  "biliJct": "xxx",
  "buvid3": "xxx"
}
```

响应 data：`BilibiliVideoPageResponse`。

### 获取 UP 主视频

```http
POST /api/bilibili-sources/up-videos
```

需要应用登录。`up` 接受纯数字 UID 或 `https://space.bilibili.com/{uid}`。`useCredentials=false` 时三项 Cookie 可省略；若匿名请求被 B站限制，可改为登录模式。

```json
{
  "up": "https://space.bilibili.com/1045711541",
  "page": 1,
  "pageSize": 20,
  "useCredentials": true,
  "sessdata": "xxx",
  "biliJct": "xxx",
  "buvid3": "xxx"
}
```

响应 data：`BilibiliVideoPageResponse`。

上述三个接口可能返回：`2009`（上游异常或响应结构无效）、`2010`（B站登录凭证失效）、`2011`（B站风控限制）。

---

## 会话接口

### 创建会话

```
POST /api/sessions
```

需要登录。

请求体：
```json
{
  "sessionType": "SINGLE_VIDEO",
  "videoId": 1
}
```

- `sessionType`：`SINGLE_VIDEO` 或 `ALL_VIDEOS`
- `SINGLE_VIDEO` 时 `videoId` 必填
- `ALL_VIDEOS` 时 `videoId` 可不传

响应 data：`SessionResponse`

### 获取会话列表

```
GET /api/sessions
```

需要登录。响应 data：`SessionResponse[]`

### 分页获取会话

```http
GET /api/sessions/page?limit=30&beforeId=100&q=关键词
```

需要登录。`limit` 默认 30，范围 1～100；`beforeId` 为可选正整数游标；`q` 为可选展示标题关键词，最多 100 字符，全部视频会话按“全部视频知识库”匹配。非法参数返回 `400`。

响应 data 为 `CursorPage<SessionResponse>`，结构和游标规则同视频分页，按会话 ID 倒序返回。原会话列表接口保留兼容。

### 获取会话详情

```
GET /api/sessions/{id}
```

需要登录。响应 data：`SessionResponse`

### 删除会话

```
DELETE /api/sessions/{id}
```

需要登录。响应 data：`null`

---

## 消息接口

### 获取消息列表

```
GET /api/sessions/{sessionId}/messages
```

需要登录。响应 data：`MessageResponse[]`

### 分页获取消息

```http
GET /api/sessions/{sessionId}/messages/page?limit=30&beforeId=100
```

需要登录。`sessionId` 为正整数；`limit` 默认 30，范围 1～100；`beforeId` 为可选正整数。不存在或不属于当前用户的会话返回 `3001`，非法参数返回 `400`。

响应 data 为 `CursorPage<MessageResponse>`。未传游标时取最近一页，传游标后取 ID 小于游标的更早消息；每页 `items` 按 ID 升序排列。存在更早消息时 `nextCursor` 为本页最小 ID，否则为 `null`。原消息列表接口保留兼容；前端初次只取最近一页，向前加载历史，收到真实 `end` 后直接合并本轮消息。

### 发送消息（流式）

```
POST /api/sessions/{sessionId}/messages/stream
```

需要登录。

请求体：
```json
{
  "content": "这个视频讲了什么？"
}
```

响应类型：`text/event-stream`

建立 SSE 前若 RAG 不可用，返回普通 `Result` 业务错误 `4003`，且不会保存本次用户消息。

`content` 最多 8000 字符，并受服务端配置的输入 token 上限约束，超限返回 `400`。全局、当前用户或当前会话的在途生成额度已满时返回普通 `Result` 业务错误 `1006`，不保存本次用户消息。额度在正常结束、失败、取消或超时后释放。

每轮最多发送一次 `start`，随后为零到多个 `content`，最终以 `end` 或 `error` 结束。只有真实 `end` 表示回答已成功保存；未收到 `end` 即断流视为中断。客户端停止或连接超时会取消上游生成。若断开时助手消息已经进入保存事务，允许该事务完成，客户端可刷新历史确认结果。

#### SSE 事件

**开始事件**
```
event: start
data: {"type":"start","userMessageId":1}
```

**内容增量**
```
event: content
data: {"type":"content","delta":"这个视频"}
```

**结束事件**
```
event: end
data: {"type":"end","assistantMessageId":2,"fullContent":"完整回答[1]","sources":[{"index":1,"bvid":"BV1DCfsBKExV","videoTitle":"视频标题","pageNumber":1,"startTimeMs":130000,"endTimeMs":156000,"snippet":"回答所依据的字幕片段","jumpUrl":"https://www.bilibili.com/video/BV1DCfsBKExV/?p=1&t=127.5"}]}
```

`sources` 始终为数组，只包含回答正文中实际出现且可映射到本次检索结果的 `[n]` 引用。旧消息、用户消息或没有合法引用的回答返回空数组。跳转地址由后端根据来源快照生成，默认比字幕片段起点提前 2.5 秒。

**错误事件**
```
event: error
data: {"type":"error","message":"错误信息"}
```

---

## 数据结构

### UserResponse

```json
{
  "id": 1,
  "username": "test_user",
  "createTime": "2026-05-12 10:00:00",
  "token": "satoken-value"
}
```

`token` 只在登录响应中一定存在。

### VideoResponse

```json
{
  "id": 1,
  "bvid": "BV1DCfsBKExV",
  "title": "视频标题",
  "description": "视频简介",
  "chunkCount": 48,
  "importTime": "2026-05-12 10:00:00",
  "status": "SUCCESS",
  "failReason": null
}
```

`status`：`IMPORTING` / `SUCCESS` / `FAILED`

### SessionResponse

```json
{
  "id": 1,
  "sessionType": "SINGLE_VIDEO",
  "videoId": 1,
  "videoTitle": "视频标题",
  "createTime": "2026-05-12 10:00:00"
}
```

`sessionType`：`SINGLE_VIDEO` / `ALL_VIDEOS`

### VideoImportBatchResponse

```json
{
  "id": 10,
  "status": "RUNNING",
  "totalCount": 1,
  "queuedCount": 0,
  "runningCount": 1,
  "succeededCount": 0,
  "skippedCount": 0,
  "failedCount": 0,
  "createTime": "2026-08-16 10:00:00",
  "updateTime": "2026-08-16 10:00:02",
  "finishTime": null,
  "items": [
    {
      "id": 101,
      "originalInput": "BV1DCfsBKExV",
      "bvid": "BV1DCfsBKExV",
      "status": "RUNNING",
      "failReason": null,
      "retryCount": 0,
      "videoId": null,
      "createTime": "2026-08-16 10:00:00",
      "startTime": "2026-08-16 10:00:02",
      "finishTime": null
    }
  ]
}
```

批次 `status`：

- `RUNNING`：仍有 `QUEUED` 或 `RUNNING` 明细。
- `COMPLETED`：全部明细均为 `SUCCEEDED` 或 `SKIPPED`。
- `PARTIAL_FAILED`：全部明细结束且至少一项为 `FAILED`。

明细 `status`：`QUEUED` / `RUNNING` / `SUCCEEDED` / `SKIPPED` / `FAILED`。时间字段格式与其他 REST 响应一致，均为 `yyyy-MM-dd HH:mm:ss`。

### BilibiliVideoPageResponse

```json
{
  "page": 1,
  "pageSize": 20,
  "total": 170,
  "hasMore": true,
  "items": [
    {
      "bvid": "BV1UJc2ezEFU",
      "title": "视频标题",
      "coverUrl": "https://i0.hdslb.com/bfs/archive/example.jpg",
      "durationSeconds": 26587,
      "ownerMid": 302417610,
      "ownerName": "UP主名称",
      "publishTime": 1736906441,
      "unavailable": false
    }
  ]
}
```

`publishTime` 为 Unix 秒时间戳。收藏夹中已失效或无 BV 的项目会标记 `unavailable=true`，前端不得选择。

### MessageResponse

```json
{
  "id": 1,
  "role": "USER",
  "content": "这个视频讲了什么？",
  "createTime": "2026-05-12 10:00:00",
  "sources": []
}
```

`role`：`USER` / `ASSISTANT`

助手消息引用来源时，`sources` 元素结构如下：

```json
{
  "index": 1,
  "bvid": "BV1DCfsBKExV",
  "videoTitle": "视频标题",
  "pageNumber": 1,
  "startTimeMs": 130000,
  "endTimeMs": 156000,
  "snippet": "回答所依据的字幕片段",
  "jumpUrl": "https://www.bilibili.com/video/BV1DCfsBKExV/?p=1&t=127.5"
}
```

该结构是生成回答时的来源快照，不依赖对应视频继续保存在本地知识库中。`jumpUrl` 指向 B站网页端对应分 P 和时间位置。

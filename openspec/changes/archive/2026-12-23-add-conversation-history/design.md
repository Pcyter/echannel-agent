# Design

## Context

现状（见 `proposal.md` 的 Why）：

- `ChatController` 每轮从 `SessionStore` 读会话、追加 `user`/`assistant` 两条 `SessionMessage` 再写回，只保存 `role/content/ts`。
- `RedisSessionStore` 单键编码为行格式，`save` 时 `keepLast(20)`，超过 64KB 再裁到 10 条，TTL 默认 120 分钟（`agent.session.ttl-minutes`）。
- `AgentScopeDialogueRuntime` 从同一 `SessionStore` 取最近 `historyRounds * 2` 条消息作为模型上下文，槽位放在 `SessionData.attributes` 的 `dialogue_slots` 键里。
- 前端 `ChatPanel` 的 `sessionId` 是内存变量，`reset()` 直接换新 id；`X-User-Id` 固定为 `web-console`（`api/client.ts`），服务端从请求头取用户标识，缺省 `anonymous`。

这些约束决定了历史不能塞进现有会话键：保留期、容量、结构化结果三者都与「短 TTL、20 条、单值 64KB」冲突。

## Goals / Non-Goals

**Goals:**

- 历史与运行时会话解耦：历史可保留 7 天、可浏览、可重命名/删除，且不改动 `POST /api/v1/chat` 的请求与响应契约。
- 历史记录能独立还原当时的回复卡片，不依赖再次调用模型。
- 旧会话续问时，模型上下文与槽位都能恢复。
- 历史读写失败不拖垮对话主链路。

**Non-Goals:**

- 不做登录、鉴权体系；用户隔离仍以网关注入的 `X-User-Id` 为维度。
- 不做全文检索、导出、跨用户共享会话。
- 不改造 `SessionStore` 的编码格式，也不改变 `agent-dialogue-memory-reasoning` 的既有语义。

## Decisions

### D1 独立的历史模型，不复用 `SessionData`

历史记录单独建模为「会话摘要 + 轮次快照」，与 `SessionStore` 并列，而不是把 `RedisSessionStore` 的 TTL 和裁剪上限调大。

- 备选 A：把 `agent.session.ttl-minutes` 调到 10080、`keepLast` 调大。问题：运行时会把 7 天的消息全塞进模型上下文（成本与噪声），单值也很快撞上 64KB；且删除/重命名会污染运行时数据。
- 备选 B：在 `SessionData` 上加 `title` 等字段。问题：历史浏览需要的 `turnCount`、`lastSnippet`、分页游标不属于运行时概念。

结论：在 `echannel-agent-core` 新增 `ConversationHistoryStore` 端口（`list` / `load` / `appendTurn` / `rename` / `delete` / `recentMessages`），`echannel-agent-app` 提供 Redis 实现。`SessionStore` 一行不改。

### D2 Redis 键空间：ZSET 索引 + HASH 摘要 + LIST 轮次

```
nxch:agent:conv:idx:{userId}              ZSET  sessionId -> 最近活跃毫秒
nxch:agent:conv:meta:{userId}             HASH  sessionId -> 摘要 JSON
nxch:agent:conv:turn:{userId}:{sessionId} LIST  轮次快照 JSON（时间正序）
```

- 列表 = `ZREVRANGEBYSCORE idx (before -inf LIMIT 0 limit)` + 一次 `HMGET meta`，两次往返即可拿到一页，避免逐会话 `GET`。
- 摘要 JSON：`{title, titleLocked, createdAt, updatedAt, turnCount, lastSnippet}`。`lastSnippet` 取助手正文前 60 字，供列表副标题使用。
- 每个会话的轮次单独成键，才能让「7 天不活跃即过期」按会话独立生效；若把轮次塞进 `meta` 的 HASH，单个 HASH 无法按字段过期。
- 前缀与 `nxch:agent:session:` 分开，避免与运行时行格式互相污染。

### D3 以「轮次」为写入单位，并携带槽位

每轮追加一条快照：

```json
{
  "ts": 1766400000000,
  "user": "帮我建一条需求",
  "assistant": {
    "text": "……",
    "status": "COMPLETED",
    "confidence": "MEDIUM",
    "steps": ["理解你的需求", "新增需求"],
    "evidence": [{"source": "...", "line": 0, "ts": "...", "snippet": "...", "masked": false}],
    "actions": [{"description": "...", "risk": "MEDIUM", "needsApproval": false}],
    "clarification": {"fields": ["需求标题"], "prompt": "请补充需求标题"},
    "degraded": false,
    "degradeReason": null
  },
  "slots": "{\"tool\":\"rdmp_requirement_create\",...}"
}
```

- 按轮写入可以用一次 `RPUSH` + `LTRIM` 保证用户消息与助手结果原子可见，不会出现「有问无答」的中间态。
- 保存 `slots` 是为了续问时恢复「已收集参数」：运行时会话过期后，仅靠文本无法可靠重建 `DialogueSlots`。
- 不保存 `usage`/`taskId`：列表与回放不需要，且能显著压缩体积。
- 单轮快照超过 32KB 时，丢弃 `evidence[].snippet` 只留来源与摘要；正文不截断。

### D4 写入放在 `ChatController`，同步 best-effort

在拿到 `AgentReply`、写完运行时会话之后、返回响应之前调用 `appendTurn`，整体 `try/catch`，异常只记 `warn` 日志（带 `traceId`、`sessionId`），不影响响应。

- 备选：异步线程池写入。问题：需要额外线程池、乱序风险、进程退出丢尾部数据；单轮一次 pipeline 往返的代价可以接受。
- 备选：在运行时内部写。问题：运行时不掌握前端可见的最终 `ChatResponse` 快照（`status`/`steps` 已组装好），且会让 core 依赖历史语义。

### D5 过期语义：消息键 TTL + 索引懒过滤

- `turn` 键与 `meta`/`idx` 在每次写入时刷新 TTL 为 7 天。
- 索引里可能存在已过期会话：列表读取时按 `updatedAt + 7 天 < now` 过滤，并顺手 `ZREM` + `HDEL` 清理；不引入定时全键扫描。
- 每用户最多 50 个会话：`ZADD` 后若 `ZCARD > 50`，取 `ZRANGE 0 -(limit+1)` 的成员逐个删除（连同 `turn` 键），保证索引与内容一致。
- 每会话最多 50 轮：`LTRIM -50 -1`，`turnCount` 按 `LLEN` 回写。

### D6 续问恢复：在进入运行时之前补齐会话

`ChatController` 现有流程改为：

1. `sessionStore.load(sessionId)`；若为空或没有消息，调用 `history.recentMessages(userId, sessionId, historyRounds * 2)`，用返回的消息与最后一轮的 `slots` 构造 `SessionData` 并 `save`。
2. 其余逻辑不变：追加本轮用户消息 → 调运行时 → 写回会话 → 写历史。

这样运行时的「最近 N 轮」逻辑无需感知历史，`agent-dialogue-memory-reasoning` 的既有要求保持成立（历史不可用时仍按空历史作答）。

### D7 接口形态

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/conversations?limit=20&before=<epochMillis>` | 返回 `{items, available}`；`available=false` 表示历史存储暂不可用，前端只提示不报错 |
| GET | `/api/v1/conversations/{sessionId}` | 返回 `{sessionId, title, createdAt, updatedAt, turns[]}` |
| PATCH | `/api/v1/conversations/{sessionId}` | 请求 `{title}`，1–50 字符；成功返回更新后的摘要 |
| DELETE | `/api/v1/conversations/{sessionId}` | 幂等删除，返回 `{deleted: true}` |

- 错误沿用 `ApiResponse.fail`：会话不存在或已过期 → HTTP 404 + 「会话不存在，可能已过期；可以新建一个会话重新开始。」；标题非法 → HTTP 400 + 「标题不能为空」/「标题最多 50 个字」。
- 新增 `ConversationNotFoundException` 交给 `GlobalExceptionHandler`，避免把内部细节带出去。
- 重命名不更新 `updatedAt`，列表顺序保持稳定；`titleLocked=true` 后不再用首条消息覆盖标题。

### D8 前端：侧栏 + 本地记住当前会话

- `ChatPanel` 左侧新增历史侧栏（窄屏折叠为顶部下拉），列表项显示标题、相对时间、末条摘要；支持「新建会话」、悬浮出现「重命名 / 删除」。
- `sessionId` 初始值从 `localStorage` 读取，没有则新建；每次切换/新建写回。页面加载时若存在 `sessionId`，调用详情接口回填消息。
- 历史消息回填时复用现有 `Item` 结构，把快照映射成 `ChatResponse` 形状，回复卡片渲染逻辑不另写一套。
- 删除当前会话后自动新建一个空会话，避免停留在已删除会话。
- 文案遵守 `qa-conversation-copy`：不出现 `Redis`、`TTL`、键名。

## Risks / Trade-offs

- **`X-User-Id` 可伪造导致越权读历史** → 历史键以用户标识分隔，但仍依赖网关剥离外部同名头并注入可信值；在 README 与配置注释中写明前提，登录/鉴权另立变更。
- **Redis 内存增长** → 会话数上限 + 轮次上限 + 7 天 TTL + 单轮 32KB 压缩；索引懒清理避免全库扫描。
- **同步写入拉高对话 P99** → 历史写入用 pipeline 一次往返，并设置独立 command timeout；异常只降级历史功能。
- **旧快照字段演进** → 轮次 JSON 用宽松反序列化（未知字段忽略、缺失字段给默认值），保证旧历史仍可展示。
- **恢复上下文与运行时裁剪叠加** → 恢复时只取 `historyRounds * 2` 条，运行时再裁一次，结果一致但不会把 7 天内容全塞给模型。
- **分页游标在并发写入下可能跳过新会话** → 采用「最近活跃倒序 + before 游标」，只保证不重复、不保证不漏新写入；新会话本就该出现在顶部，可接受。
- **网关 CORS 未放行 `PATCH`** → 联调实测浏览器带 `Origin` 调用重命名会得到 403「Invalid CORS request」，前端只弹「重命名失败」。已把 `PATCH` 加入 `GatewayCorsConfig.allowedMethods`（原为 GET/POST/PUT/DELETE/OPTIONS）；纯后端直连（`curl` 不带 `Origin`）不复现，容易漏测。

## Migration Plan

1. 先发后端：新增历史端口、Redis 实现、四个接口与写历史逻辑；`agent.conversation.*` 配置给默认值（保留 7 天、每用户 50 会话、每会话 50 轮），未配置 Redis 时历史接口返回 `available=false`，对话不受影响。网关同步放行 `PATCH`，否则浏览器侧重命名不可用。
2. 再发前端：历史侧栏默认展示；如需回滚，隐藏侧栏入口即可，后端写历史可继续（数据在 TTL 后自然回收）。
3. 无数据迁移：历史从上线后第一轮对话开始积累；旧运行时会话不回溯进历史。

## Open Questions

- 是否需要「清空全部历史」与按关键词搜索历史会话；两者都不改变现有规格与任务拆分，可后续独立变更补充。

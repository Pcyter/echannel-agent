# Tasks

## 1. 历史领域模型与端口（echannel-agent-core）

- [x] 1.1 新增 `ConversationTurn`（`ts`、`user`、`assistant` 快照、`slots`）、`ConversationSummary`（`sessionId`、`title`、`createdAt`、`updatedAt`、`turnCount`、`lastSnippet`）、`ConversationPage`（`items`、`available`、`nextBefore`）与 `ConversationHistoryStore` 端口（`page` / `load` / `appendTurn` / `rename` / `delete` / `recentMessages`）；验证：`mvn -q -pl echannel-agent-core -am -DskipTests package` 通过，且 `SessionStore`、`SessionData` 无 diff。
- [x] 1.2 为端口补边界单元测试（空白标题、超 50 字标题、轮次上限裁剪、缺失字段宽容解析），验证：`mvn -q -pl echannel-agent-core test` 通过。

## 2. Redis 历史存储（echannel-agent-app）

- [x] 2.1 新增 `ConversationProperties`（`retention-days=7`、`max-sessions=50`、`max-turns=50`、`snippet-length=60`）并在 `application.yml` 与 README 配置说明中登记；验证：启动日志打印生效值，未配置时使用默认值。
- [x] 2.2 实现 `RedisConversationHistoryStore`：三个键空间（`idx` ZSET / `meta` HASH / `turn` LIST）、按轮 `RPUSH` + `LTRIM` + `EXPIRE`、`lastSnippet` 截断、每用户会话数超限时淘汰最旧会话（连带删除 `turn` 键）；验证：单测断言写入的键名、TTL、`LTRIM` 区间与淘汰顺序。
- [x] 2.3 实现列表读取：`ZREVRANGEBYSCORE` + 一次 `HMGET`、过滤 `updatedAt` 超过 7 天的条目并顺手 `ZREM`/`HDEL`、返回 `nextBefore` 游标；验证：单测覆盖「过期条目不出现在列表且被清理」「`before` 游标分页不重复」。
- [x] 2.4 实现单轮 32KB 压缩（丢弃 `evidence[].snippet`，正文不截断）与旧快照宽容反序列化；验证：单测构造超大轮次与缺字段 JSON，断言压缩后写入体积下降且详情仍可解析。

## 3. 历史 HTTP 接口

- [x] 3.1 新增 `ConversationController` 与 DTO（列表、详情、重命名、删除），路径与方法按 design D7；验证：MockMvc 测试覆盖四个接口的成功响应结构与字段名。
- [x] 3.2 新增 `ConversationNotFoundException` 并在 `GlobalExceptionHandler` 映射为 404「会话不存在，可能已过期；可以新建一个会话重新开始。」；标题非法映射为 400「标题不能为空」/「标题最多 50 个字」；验证：MockMvc 断言状态码与文案，且响应体不含异常类名与 Redis 键名。
- [x] 3.3 历史存储不可用时列表返回 `available=false` 与空 `items`、详情返回 503 可读提示；验证：注入抛异常的存储桩，断言接口不返回 500 堆栈且对话接口仍可用。

## 4. 对话主链路接入

- [x] 4.1 `ChatController` 在返回前 `appendTurn`（best-effort，异常只 `warn` 并带 `traceId`）；验证：单测让 `appendTurn` 抛异常，断言 `ApiResponse.code=0` 且返回正文与本轮结果一致。
- [x] 4.2 续问恢复：运行时 `SessionData` 为空时用 `history.recentMessages(userId, sessionId, historyRounds*2)` 与最后一轮 `slots` 重建会话再进运行时；验证：单测断言恢复后的 `SessionData.messages` 与 `dialogue_slots` 被运行时读取，且新消息追加到同一 `sessionId`。
- [x] 4.3 更新 README「对话历史」章节（接口、配置项、`X-User-Id` 隔离前提），验证：按文档中的 curl 示例可拉到列表与详情。

## 5. 前端历史侧栏（echannel-agent-web）

- [x] 5.1 `types.ts` 增加 `ConversationSummary` / `ConversationDetail` / `ConversationPage`，`api/client.ts` 增加 `conversations`、`conversation`、`renameConversation`、`deleteConversation`；验证：`npm run build` 通过，类型无 `any`。
- [x] 5.2 新增 `ConversationSidebar.vue`（列表、相对时间、空状态「暂无历史对话」、悬浮重命名/删除、新建会话），并接入 `ChatPanel`；验证：`npm run build` 通过，空状态与列表文案不含 `Redis`/`TTL`/键名。
- [x] 5.3 当前会话写入 `localStorage`，页面加载时按 `sessionId` 拉详情回填消息；删除当前会话后自动新建空会话；验证：手动刷新页面后消息仍在、续问请求携带同一 `sessionId`。
- [x] 5.4 历史快照映射回现有 `Item`/`ChatResponse` 渲染，澄清、降级、依据、步骤卡片与原回复一致；验证：打开一个含澄清与一个含降级的会话，界面元素与当时一致。（用 `NEEDS_CLARIFICATION` + `degraded` 两轮快照写入 Redis 后打开：出现「待补充」「待确认：需求标题、优先级｜请补充需求标题和优先级。」「已降级」「本次未能完成：…」与依据 `rdmp:0 …（已脱敏）`、步骤两条，映射一致）

## 6. 集成验证

- [x] 6.1 启动 app + 前端，走完整链路：对话 → 刷新 → 列表出现该会话 → 点开还原 → 续问追加 → 重命名 → 删除；验证：每步结果符合 `specs/chat-conversation-history/spec.md` 的场景，Redis 中 `idx`/`meta`/`turn` 三类键的 TTL 均约为 7 天。（六步全过：删除走真实点击并接受原生 confirm「删除「渲染核对样本」后不可恢复，确认删除？」，`localStorage` 切到新会话 `sess-af7522d7`，列表与 `GET /conversations` 同步移除；`TTL=604800`）
- [x] 6.2 回归：`mvn -q test` 全绿、`npm run build` 通过；抽查一次超限场景（第 51 个会话）确认最旧会话被淘汰且 `turn` 键同步删除。（`mvn -o test` 全模块 BUILD SUCCESS：core / app 109 / rdmp 16 / gateway 9，0 失败；`npm run build` 通过；55 个会话后 `HLEN=50`、`ZCARD=50`、`evict-001` 的 `turn` 键已删、`evict-055` 存在）

## Workflow follow-up

- 归档前先把 `specs/chat-conversation-history/spec.md` 的增量同步进 `openspec/specs/chat-conversation-history/spec.md`，再移动变更目录。
- 归档后核对主规格无残留旧口径，并回填本次实施 commit 号。

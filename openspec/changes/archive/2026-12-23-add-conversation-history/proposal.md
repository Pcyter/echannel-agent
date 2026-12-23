# Proposal

## Why

对话目前只把消息写进带 120 分钟 TTL、最多 20 条的运行时会话，前端 `sessionId` 仅存在内存里：刷新页面就丢上下文，也没有任何入口回看昨天的问答。用户想复现一次结论或接着上次的话题继续问，只能重新描述一遍需求。

## What Changes

- 新增对话历史持久化：每轮把用户输入与助手完整结果快照写入 Redis，与运行时会话分离，保留 7 天。
- 新增按用户隔离的会话索引，记录标题、最近活跃时间、消息数与末条摘要，支持按最近活跃倒序分页。
- 新增历史会话读取接口，返回按时间正序的完整消息与结构化结果（阶段状态、置信度、步骤、依据、待确认信息），前端可原样还原当时的回复卡片。
- 新增重命名与删除会话能力；删除同时清理消息与索引，避免残留。
- 支持在历史会话中继续问答：打开旧会话后继续提问，运行时上下文包含该会话历史；运行时会话已过期时由历史记录恢复。
- 前端对话视图增加历史会话侧栏：列出历史会话、点击加载、新建会话、重命名、删除；刷新页面后仍停留在当前会话。
- 历史写入失败 SHALL NOT 影响当轮对话成败；Redis 不可用时对话照常返回，仅历史功能降级。

## Capabilities

### New Capabilities

- `chat-conversation-history`: 对话历史的持久化、按用户隔离的会话索引与列表、历史消息读取、重命名与删除、在历史会话中继续问答，以及 7 天保留与容量上限约束。

### Modified Capabilities

（无。现有 `agent-dialogue-memory-reasoning` 的「规划上下文包含会话历史」语义不变，本变更只是让历史在运行时会话过期后仍可恢复，不改变该能力的既有要求。）

## Impact

- 代码：
  - `echannel-agent-core`：新增历史记录端口（会话摘要、轮次快照、增删改查），与现有 `SessionStore` 并列，不修改其契约。
  - `echannel-agent-app`：新增 Redis 历史存储实现、`ConversationController`（列表/详情/重命名/删除），`ChatController` 在返回前写入历史；启动装配与配置项（保留天数、每用户会话上限、每会话消息上限）。
  - `echannel-agent-web`：`ChatPanel` 增加历史侧栏与加载/重命名/删除交互，`api/client.ts` 增加四个历史接口，`types.ts` 增加历史 DTO。
- 接口：`POST /api/v1/chat` 请求与响应契约不变；新增 `GET /api/v1/conversations`、`GET /api/v1/conversations/{sessionId}`、`PATCH /api/v1/conversations/{sessionId}`、`DELETE /api/v1/conversations/{sessionId}`。
- 存储：新增 Redis 键空间（会话索引 + 会话消息），与 `nxch:agent:session:*` 分前缀隔离；索引与会话消息共用 7 天 TTL。
- 兼容性：历史功能为增量能力，未接入前端或未配置 Redis 时，对话主链路行为保持不变。

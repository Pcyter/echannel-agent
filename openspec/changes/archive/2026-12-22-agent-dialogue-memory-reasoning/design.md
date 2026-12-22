# Design

## Context

对话链路现状：`ChatController.chat()` 先 `sessionStore.load()`、追加 user 消息、构造 `AgentRequest` 调用 `agentRuntime.invoke()`、再追加 assistant 消息并保存；但 `RequirementDialogueRuntime` 只把 `request.input()` 交给 `LlmToolCallPlanner.plan(String)`，规划器用 `system + user` 两条消息单次调用模型。`plan()` 的提示词第 5 条要求「缺少必填字段时不要猜测」，返回 `tool=null` 即由运行时直接 `clarify()`，用量固定 `Usage.unavailable()`。`AgentRequest.maxRounds` 目前只是字段，从未参与编排。

会话存储已有两种实现：`InMemorySessionStore` 与 `RedisSessionStore`。后者 `encode()` 只写消息行，`decode()` 固定返回 `Map.of()` 作为 `attributes`，因此槽位若放在 `SessionData.attributes` 中，Redis 通道下会丢失。模型侧 `ModelGateway.chat(List<ModelMessage>, ModelOptions)` 与 `ModelMessage` 已支持多轮消息，无需改接口；所有调用仍经 `GuardedModelGateway` 出网。

行为契约见 `specs/agent-dialogue-memory-reasoning/spec.md`，动机见 `proposal.md`。

## Goals / Non-Goals

**Goals:**

- 让规划器拿到同一会话的历史消息与槽位，使跨轮指代可解析。
- 用确定性规则补全「用户明示授权生成」的字段，其余字段缺失时定向追问。
- 在单次请求内做有界多轮规划，把缺失字段与上游错误回灌给模型。
- 保持默认拒绝、目录白名单、`allowedTools` 显式授权与出网守门不变。

**Non-Goals:**

- 不引入 AgentScope 或完整 ReAct 框架；循环限定在 RDMP 对话运行时内部。
- 不引入真正的用户鉴权/权限系统；`X-User-Id` 透传与演示边界不变。
- 不跨会话共享记忆，不做长期记忆向量检索。
- 不猜测业务语义字段（项目/需求名称、描述、负责人），不代用户确认写操作。
- 不改前端；可解释性通过现有 `reply.text()` 呈现。

## Decisions

### 1. 历史从哪里进入规划器

`RequirementDialogueRuntime` 直接注入 `SessionStore`，按 `request.sessionId()` 读取会话并交给规划器；不修改 `AgentRequest` 契约。

- **理由**：`ChatController` 在调用运行时之前已经把当前 user 消息写入会话，因此载入的消息列表天然包含当前输入，规划器无需重复拼接；改动集中在 app 层，其他 `AgentRuntime` 调用方（如 P3）不受影响。
- **备选**：把历史塞进 `AgentRequest.variables` —— 否决，`Map<String,Object>` 弱类型、易被误用，且要求所有调用方同步改造；`maxRounds` 保持原字段语义，仅在本运行时真正生效。
- **约束**：规划器只取最近 N 条（默认 10，配置 `agent.dialogue.history-rounds`），并且不再把 `request.input()` 作为第二条 user 消息追加，避免同一句话出现两次。

### 2. 槽位状态载体与 Redis 兼容

槽位快照以 JSON 存放于 `SessionData.attributes` 的固定键 `dialogueSlots`（意图、已收集字段、字段来源、待确认字段）。`RedisSessionStore` 扩展行格式 v2：首行 `v2|createdAt|updatedAt|attributesBase64`，消息行格式不变；`decode()` 遇到 `v1|` 时按旧逻辑解析并给空 attributes，保证历史会话可读。

- **理由**：复用既有 `SessionStore` 与 TTL，不新增基础设施；`SessionData` 已有 `attributes` 与 `withAttribute()`，语义吻合。
- **备选**：新建独立 `DialogueSlotStore` —— 否决，多一个组件、多一套 TTL/清理，且与会话生命周期不一致。
- **注意**：`ChatController` 当前先 load 后 save，运行时内部修改的槽位需要在响应写回前同步到同一 `SessionData`；采用「运行时返回槽位快照 → 控制器 `withAttribute()` 后统一 save」的方式，避免两处写覆盖。

### 3. 字段补全采用声明式策略，不做自由推理

每个工具入参字段声明三类策略：`REQUIRED_USER`（必须用户提供）、`GENERABLE`（用户明示授权后可生成）、`OPTIONAL`。`rdmp_project_create.projectCode` 标为 `GENERABLE`：仅当用户输入或会话槽位包含「你来生成 / 自动生成 / 你定」等授权表达时，生成 `PROJ` + `yyyyMMddHHmmss` + 4 位大写十六进制（共 22 字符，满足 `^[A-Z0-9_-]{1,32}$`），来源标记为 `system-generated`；`name` 保持 `REQUIRED_USER`。

- **理由**：截图中的失败是「本可确定的字段被当成必须用户给」，而非模型理解力不足；确定性规则可测试、可复现，且不会编造业务语义。
- **备选**：让模型自行编造编码 —— 否决，格式与唯一性不可控，且难以区分来源；`ProjectCreateTool` 仍保留自身正则校验作为最后防线。
- **上游重复编码**：作为可反馈错误进入下一轮，重新生成后缀再试一次；不得静默覆盖已有项目。

### 4. 有界循环与早停

`RequirementDialogueRuntime.invoke()` 内实现循环：`plan -> validate -> feedback -> re-plan`。每轮调用规划器一次，聚合 `Usage`。出现以下情况立即收敛：

1. 产出可执行工具调用 → 授权、绑定、执行一次，返回结果。
2. 仅缺 `REQUIRED_USER` 字段 → 返回定向澄清，不再空转。
3. 状态无变化（既无新槽位也无新反馈）→ 终止。
4. 达到 `maxRounds`（默认 8，硬上限 16 仍由 `AgentRequest` 校验）→ 返回待确认清单并标注终止原因。

工具执行只允许一次；WRITE 工具的执行失败（如重复编码）在「状态变化」条件下允许再规划一次，但不得重复执行已成功的写操作。

- **理由**：`maxRounds` 已存在于契约中，用它约束循环既兼容又无需新增字段；早停避免模型空转推高成本与延迟。
- **备选**：无上限的 while 循环 —— 否决，无法保证收敛；固定两轮 —— 否决，无法覆盖上游错误反馈。

### 5. 澄清协议与可解释回复

`ToolCallPlan` 保留 `tool` / `arguments` / `reason`，新增 `missingFields`、`derivedFields`、`usedContext` 三个可选字段；运行时据此渲染统一回复结构：已用上下文 / 推导字段及来源 / 待确认字段 / 思考轮次。澄清回复 `Confidence.LOW`，执行成功回复 `Confidence.MEDIUM`（与既有口径一致），`usage` 为各轮实际调用之和。

- **理由**：把「为什么卡住」变成结构化数据，而不是依赖模型自然语言里的 `缺少必填字段: ...` 文本，截图中的三类失败才能被稳定修复。
- **备选**：继续解析 `reason` 字符串 —— 否决，格式不稳定，无法驱动补全与重试。

### 6. 安全边界

规划器提示词仍固定 6 工具目录、未知字段直接拒绝；`authorize()` 逻辑原样保留；系统补全只发生在已知字段且通过强类型 `bindInput()`，不改变权限判定；所有模型调用继续经 `GuardedModelGateway`，审计不旁路。

## Risks / Trade-offs

- **[模型幻觉]** 模型可能在多轮中编造工具名或参数 → 目录白名单与 `bindInput()` 保持严格拒绝，补全只作用于声明为 `GENERABLE` 的已知字段；代价是自然语言容错仍有限。
- **[生成编码重复]** `PROJ + 时间戳` 在并发下可能撞码 → 把上游错误回灌并重新生成后缀，最多再试一次；仍失败则返回待确认清单，不伪造成功。
- **[历史膨胀与敏感数据]** 历史进入模型上下文会增加出网体积 → 默认只取最近 10 条，仍受 `max-payload-bytes` 与 `GuardedModelGateway` 脱敏约束；Redis 侧沿用 `keepLast(20)` 与 64KB 裁剪。
- **[Redis 格式升级]** v2 编码若写坏会导致会话不可读 → 保留 v1 读取分支，编码失败时回退 v1 并告警；升级前先在测试覆盖 v1→v2 往返。
- **[轮次成本]** 多轮规划增加模型调用 → 早停条件（状态无变化立即终止）与默认 8 轮上限，且每轮反馈只包含增量信息。
- **[双写覆盖]** 运行时与控制器都写会话 → 槽位快照统一由控制器在 `invoke()` 返回后一次写回，运行时不直接 `save()`。

## Migration Plan

1. 新增槽位模型与工具字段策略声明；扩展 `RedisSessionStore` 为 v2 并补 v1 兼容测试。
2. 改造 `LlmToolCallPlanner`：接收历史消息与槽位、输出结构化澄清；补多轮上下文与解析单测。
3. 改造 `RequirementDialogueRuntime`：实现有界循环、字段补全、用量聚合；控制器写回槽位快照；补循环与授权单测。
4. 用截图三轮场景做集成验证：名称先行 → 授权生成编码 → 指代「之前提交过」；同步 UAT 与 `spec.md` R-08 / §8.3。
5. 回滚：本变更不触碰 RDMP 服务与数据库，回退 app 代码即可；Redis v1 数据仍可读，无需数据迁移。

## Open Questions

无。

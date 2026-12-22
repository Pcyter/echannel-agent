# Proposal: 对话式 Agent 的记忆、逻辑分析与循环思考

## Why

`/api/v1/chat` 目前是单轮规划：`ChatController` 每轮都把消息写入 `SessionStore`，但 `LlmToolCallPlanner.plan(request.input())` 只拿到当前一句话，历史从未回到规划器；规划器提示词又硬性规定「缺少必填字段时不要猜测」，`RequirementDialogueRuntime` 在 `tool=null` 时立即返回低置信度澄清，用量固定为 `Usage.unavailable()`（界面显示 0 tok）。现场截图连续三轮都卡住：说「创建一个项目，名称为：测试项目」被判缺 `projectCode`；回「项目编码你来生成」反而被判缺 `name`（上一轮名称被丢掉）；再说「项目名称之前已经提交过了」被判「无法判断意图」。对话既记不住上下文，也不会做字段推导，更不会追问后重试。

## What Changes

- **会话记忆注入**：规划时读取同一 `sessionId` 最近 N 轮消息，连同源会话的槽位状态一起传给模型，使「之前 / 上面 / 你来生成」等指代可解析。
- **槽位状态跨轮继承**：在会话中持久化「当前工具意图 + 已收集槽位」（如 `name`、`projectCode`），后续轮次在已有槽位上增量补全，不再每轮从零开始。
- **逻辑分析与字段补全**：区分两类字段——可由确定性规则推导或用户明示授权生成的字段（例如「项目编码你来生成」时生成符合 `^[A-Z0-9_-]{1,32}$` 的候选码），由系统补全并在回复中标注来源；不可推导的业务字段（名称、描述、负责人）必须向用户定向追问，不得猜测。
- **有界循环思考**：运行时实现 `规划 → 校验 → 反馈缺失/错误 → 再规划` 的循环，受 `maxRounds` 约束；每轮把上一轮具体缺失字段或上游错误回灌给模型，达到上限仍未收敛则给出明确待确认清单，不以伪造成功收口。
- **可解释回复**：回复文本统一给出「已用上下文 / 推导字段及来源 / 待确认字段 / 思考轮次」，`confidence` 与 `usage` 反映实际规划轮次，不再固定 0 tok。
- **安全边界不变**：6 工具目录白名单、`allowedTools` 显式授权、默认拒绝、`GuardedModelGateway` 出网守门与审计全部保留；补全字段不得绕过授权，WRITE 工具仍需显式勾选。
- **Redis 会话兼容**：`RedisSessionStore` 当前只编码消息、解码时丢弃 `attributes`；扩展为 v2 行格式以持久化槽位，同时保持 v1 数据可读。
- **BREAKING**：`tool=null` 不再只返回笼统澄清，而是携带「待确认字段 + 已用上下文」的结构化澄清；依赖原文 `缺少必填字段: ...` 断言的 UAT 用例需同步。

## Capabilities

### New Capabilities

- `agent-dialogue-memory-reasoning`: 对话会话的多轮记忆、槽位继承、字段推导、定向追问与有界循环规划能力，覆盖「记住上下文、补全可推导字段、追问缺失字段、多轮收敛」的可观察行为。

### Modified Capabilities

无（`openspec/specs/` 当前无既有规格）。

## Impact

- **后端 app**：`ChatController`（会话读取与回写时机）、`RequirementDialogueRuntime`（循环编排）、`LlmToolCallPlanner`（多轮消息、澄清结构、字段补全反馈）、新增槽位状态组件、`RedisSessionStore`（v2 编码）、`ProjectCreateTool`（必填/可生成字段声明）。
- **后端 core**：`SessionData` / `SessionStore` 契约不变，仅扩展槽位持久化编码；`AgentRequest.maxRounds` 首次真正用于限制规划轮次。
- **后端 model**：`ModelGateway` / `ModelMessage` 已支持多轮消息，无需改接口；所有规划调用继续经 `GuardedModelGateway`。
- **前端**：无需改动；现有对话页直接展示 `reply.text()`，可解释回复随文本呈现。
- **测试**：`LlmToolCallPlannerTest`、`RequirementDialogueRuntimeTest` 扩展为多轮/槽位/循环用例；新增槽位持久化与 v1→v2 Redis 兼容测试；UAT 澄清口径同步。
- **文档**：`spec.md` R-08 / §8.3、`docs/rdmp-deliverables/14.UAT测试执行报告.md` 同步新链路。
- **依赖**：无新增 Maven 依赖（Jackson 已由 `spring-boot-starter-web` 提供）。

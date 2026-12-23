# Proposal

## Why

当前对话运行时（`RequirementDialogueRuntime`）把「多轮思考、记忆、工具编排」全部手写在一次请求的 for 循环里，导致三个问题：普通问答容易被工具 JSON 协议劫持成模板回复；多轮进展对使用者不可见（只能从文本里猜）；后续要加的推理能力都得继续往同一个类里堆。AgentScope 提供了现成的 agent 抽象（ReAct 式循环、记忆、工具注册、并行/子 agent），把这条链路迁过去可以让「思考—记忆—回答」有稳定骨架，同时把用户可见的多轮状态单独暴露出来。

## What Changes

- **BREAKING（内部）**：以 AgentScope 为基础的对话运行时替换现有 `RequirementDialogueRuntime`（连同其直构测试），不再保留双运行时；对外的 `/api/v1/chat` 请求契约不变。
- 模型调用必须走自定义 `Model` 适配器接 `GuardedModelGateway`，不使用 AgentScope 自带的 anthropic/dashscope 扩展，守门（出网内容检查、脱敏、审计）保持不变。
- 工具仍以模型结构化 JSON 选择，注册到 AgentScope 的工具只允许 `rdmp_requirement_create`、`rdmp_requirement_query`、`rdmp_requirement_approve`，写操作仍受 `allowedTools` 显式授权约束。
- 会话记忆从「槽位 + 最近 N 轮消息」升级为 AgentScope 的 memory 组件，保持同一 `sessionId` 内的槽位继承语义与 `memory`/`redis` 两种会话存储兼容。
- 响应新增可选字段（向后兼容，缺省不返回）：`status`（本轮所处阶段）、`steps`（本轮做过的步骤摘要）、`clarification`（待确认信息）；旧前端不读这些字段也能正常工作。
- 修正主规格 `agent-dialogue-memory-reasoning` 中「有界循环思考」的旧口径（终止原因、思考轮次、待确认清单措辞）与当前实现对齐。

## Capabilities

### New Capabilities

- `chat-response-traceability`: 对话响应对多轮进展的可解释输出（阶段状态、步骤摘要、待确认信息），以及这些字段的向后兼容与降级语义。

### Modified Capabilities

- `agent-dialogue-memory-reasoning`: 运行时改为 AgentScope 承载多轮记忆与推理；「有界循环思考」的口径由「终止原因/思考轮次」改为「已处理轮次/待确认信息」。
- `rdmp-dialogue-tool-calling`: 明确工具调用在 AgentScope 运行时下仍由模型 JSON 发起、仍经守门网关与授权边界，工具目录与默认拒绝规则不变。

## Impact

- 代码：`echannel-agent-app` 的 `rdmp` 对话运行时（替换）、新增 AgentScope 适配层；`echannel-agent-core` 的 `AgentReply` 增加可选字段；`echannel-agent-app` 的 `ChatResponse` 与 `ChatController` 映射；`echannel-agent-web` 与静态页可选展示新字段；相关单测与集成测试重写。
- 依赖：新增 `io.agentscope:agentscope-core`（当前稳定 2.0.5，JDK 17+，本项目 JDK 21）。其自带 Jackson 2.21.1 与 Spring Boot 4.0.8 托管的 Jackson 3.1.5 并存，Reactor 3.8.2 与 Boot 的 reactor-bom 2025.0.7 需对齐，需在父 POM 里显式管理版本并验证。
- 构建/部署：内网私服 `echannel_virtual` 是否代理 `io.agentscope` 尚未验证（探测时该私服主机不可达，本地仓库也无该构件）；若不代理，需要运维加代理或改用离线依赖，这会直接决定该变更能否在流水线构建。
- 文档：`README`、`spec.md` 中运行时相关描述与 `openspec/specs` 同步。

# Design

## Context

当前对话链路已有两条并存路径：`RequirementDialogueRuntime` 中 `RequirementIntentRouter` 的确定性槽位解析（支持需求 create/query/approve），以及 `LlmToolCallPlanner` 的模型输出 JSON 规划（由 `llmToolCall` 开关触发，复用同一 `authorize()`）。模型规划器按 `ToolRegistry` 全部注册工具生成提示词，参数通过反射绑定到 `AgentTool.inputType()` record。RDMP 侧已有需求 U05/U06/U07/U09 与项目 U01/U02/U03/U04 REST 接口；`RdmpClient` 目前只封装了需求接口，前端只暴露 2 个 WRITE 工具授权勾选框。见 `proposal.md` 的动机与规格 `specs/rdmp-dialogue-tool-calling/spec.md` 的行为契约。

## Goals / Non-Goals

**Goals:**
- 对话框所有 RDMP 工具调用统一经大模型整理 JSON，消除确定性旁路，保证「模型提案 → 系统校验 → 工具执行」单一链路。
- 补齐 6 工具集（需求 3 + 项目 3），其中项目归档承担项目冻结语义。
- 保持后端默认拒绝与显式授权边界，授权面收敛到 6 个 RDMP 工具。

**Non-Goals:**
- 不新增 RDMP 项目审批状态机、数据库字段或前端需求页流程（项目仅复用既有 U01-U04）。
- 不引入真实用户鉴权、会话级权限系统、工具调用幂等键或审计落库（沿用 `X-User-Id` 透传与 `AUDIT` 日志）。
- 不接入 AgentScope / 多轮 ReAct；仍为单轮 JSON 规划 + 单次工具执行。

## Decisions

### 1. 移除确定性路由的工具调用旁路
`RequirementDialogueRuntime.invoke()` 不再根据 `RequirementIntentRouter` 执行 create/query/approve；模型输出 `tool=null` 时返回含 reason 的低置信度澄清回复（符合增量规格场景）。`ChatRequest.llmToolCall` 与 `AgentRequest.variables["llmToolCall"]` 随之移除，避免用开关区分两条工具链。
- **理由**：规格要求工具调用「须经过大模型整理 JSON」，保留旁路会让同一操作出现行为与置信度不一致的两条路径。
- **备选**：保留确定性路由作为 mock 通道回退 —— 否决，会破坏「必经大模型」约束并造成 UAT 语义分裂。

### 2. 两层授权：目录白名单 + 会话白名单
模型提示词的工具目录固定为 6 个 RDMP 工具名（从 `ToolRegistry` 过滤取得），而非全部注册工具。执行前仍由 `authorize()` 校验：`READ_ONLY` 默认放行；`WRITE` 必须在 `allowedTools` 显式列出，否则 `ToolNotAllowed / 授权`。模型返回未注册或非目录工具名时由 `ToolRegistry.require()` 直接拒绝。
- **理由**：把模型可选面收敛到业务工具集，同时不削弱既有的默认拒绝安全边界（UAT-4 的未授权断言继续有效）。
- **备选**：放开全部注册工具或按 `allowedTools` 直接生成提示词 —— 前者扩大模型可触达面（含日志/配置工具），后者会让提示词随授权变化而难以稳定评测。

### 3. 项目工具与客户端扩展
`RdmpClient` 增加 `CreateProjectRequest`、`ProjectView`、`ProjectDetail` DTO 与 U01/U02/U03/U04 调用；新增三个 `AgentTool` 实现，工具名与入参如下：
| 工具 | 权限 | 入参 record | 上游 |
|---|---|---|---|
| `rdmp_project_create` | WRITE | `projectCode, name, description, owner` | U01 |
| `rdmp_project_query` | READ_ONLY | `id`（可选，提供时走 U03 详情，否则 U02 列表） | U02/U03 |
| `rdmp_project_archive` | WRITE | `id` | U04 |
`rdmp_project_archive` 与 `rdmp_project_create` 的 `operator` 同样取 `ToolContext.userId()`（`X-User-Id`）。需求 3 工具保持不变，`rdmp_requirement_approve` 仍只支持 `approve`，不含 `reject`/`rework`。
- **理由**：与现有 `AgentTool` 契约（`inputType()` 为强类型 record）和 `LlmToolCallPlanner.bindInput()` 反射绑定完全兼容，无需新增框架。

### 4. 前端授权开关与模型通道约束
静态页与 Vue 对话页移除 `llmToolCall` 开关，授权勾选扩展为 4 个 WRITE 工具（新增需求、审批需求、创建项目、归档项目），默认全不勾选；`api.chat()` 去掉 `llmToolCall` 参数。模型提示词维持 `temperature=0`、`maxTokens=512`，经 `GuardedModelGateway` 出网并留审计。默认 `mock` 通道不产出 JSON，工具调用明确降级 `ToolCallInvalid / 参数`，需配置真实模型通道（`newland`/`dashscope`/`ollama`/`agnes`）。
- **理由**：默认拒绝是演示环境唯一可执行的写操作防护；诚实降级优于伪造工具调用结果。

### 5. 统一回复形态
所有经模型规划执行的工具调用返回 `Confidence.MEDIUM`，evidence source 为工具名、snippet 为工具摘要，Action 标注权限级别与风险（WRITE=MEDIUM，READ_ONLY=LOW）。上游错误码（如 1004、1008、1005）进入 evidence，不伪造成功。

## Risks / Trade-offs

- **[无鉴权写操作]** `X-User-Id` 可伪造、需求创建无幂等键、项目归档不可撤销 → 保持内网演示边界与显式授权勾选；后续引入真鉴权与幂等键。
- **[模型幻觉]** 模型可能编造参数字段或工具名 → 严格 record 绑定 + 6 工具白名单直接拒绝；代价是自然语言容错降低，需通过提示词中的字段清单缓解。
- **[mock 通道不可用]** 默认 `mock` 无法执行任何工具调用 → 在界面提示与文档中说明需配置真实模型，并在启动时可给出模型通道提示；不以确定性路由伪造「大模型调用」。
- **[契约变更]** 移除确定性路由与 `llmToolCall` 开关为 BREAKING 变更 → 同步更新 UAT-1/UAT-4、`spec.md` R-08 与 `docs/rdmp-deliverables/13`、`14`，避免口径漂移。

## Migration Plan

1. 先合入后端 3 个项目工具、目录白名单与单一 LLM 链路，并更新单测。
2. 同步前端授权开关与文档/UAT 口径；配置真实模型通道后跑 6 工具授权与拒绝用例。
3. 回滚：本变更未改 RDMP 服务与数据库，可通过回退 app/web 代码恢复；若仅需临时恢复旧体验，可重新接回 `RequirementIntentRouter` 分支（不建议与规格并存）。

## Open Questions

无。

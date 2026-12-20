# ADR：对话式需求管理采用「确定性意图路由 + HTTP 复用 RDMP」，不引入框架级 function-calling

| 字段 | 值 |
|---|---|
| 编号 | ADR-20261220-01 |
| 状态 | 已接受 |
| 关联任务 | TASK-20261220-rdmp-dialogue |
| 决策人 | Opus |

## 背景

用户要求三项连贯能力：抽取需求新增/审批/查询接口、在对话模式实现这三类操作、调用对话查询需求并分析。现状：RDMP（:8084）已有完整 REST 接口与状态机；app（:8081）的 `DefaultAgentRuntime` 是单轮占位实现，只把工具名写进 system prompt，**从不真正调用工具**；`ToolRegistry` 已具备默认拒绝与权限校验，但没有任何业务工具注册。

## 决策

1. **编译零依赖**：app/tools 不依赖 rdmp 模块；新增 `RdmpClient` 用 Spring `RestClient` 经 HTTP 调用 :8084，与 FRD「与智能对话编译零依赖，仅审批后单向回调」定位一致。
2. **三个强类型 AgentTool**：`rdmp_requirement_create`(WRITE)、`rdmp_requirement_approve`(WRITE)、`rdmp_requirement_query`(READ_ONLY)，入参为 record 而非 Map，沿用 `SummarizeLogTool` 的既有范式。
3. **确定性意图路由**：新增 `RequirementIntentRouter` + `RequirementDialogueRuntime`（`@Primary` AgentRuntime），基于关键词与槽位正则解析中文意图；命中业务意图则走工具调用并组装 `AgentReply`（evidence/actions/confidence），未命中则委托原 `DefaultAgentRuntime`，保持既有 mock 对话行为不回归。
4. **权限口径**：query(READ_ONLY) 默认放行；create/approve(WRITE) 必须在会话 `allowedTools` 显式列出，经 `ToolRegistry.require(name, allowedTools, permissions)` 校验；操作人取 `ToolContext.userId()` 透传 X-User-Id。
5. **失败即降级**：上游 code≠0 或 HTTP 异常 → `ToolException` → `AgentReply.degraded`，保留错误码作为 evidence，不伪造数据。

## 理由

1. local/mock 通道无 function-calling 能力，确定性规则可单测、可复现，满足「验收不伪造」红线。
2. 复用既有 REST 契约，RDMP 零改动，变更半径最小，不触碰状态机/数据表。
3. `@Primary` 包装而非替换 `DefaultAgentRuntime`，保留既有对话/守门/审计链路，回归风险低。
4. 写操作显式授权与既有 `AgentRequest`（allowedTools 为空仅 READ_ONLY）口径一致。

## 被否决的方案

| 方案 | 否决原因 |
|---|---|
| app 直接编译依赖 rdmp 模块 | 违反 FRD 编译零依赖定位；rdmp 独立部署，耦合部署面 |
| 等真模型 function-calling 再实现 | local/mock 无法验收；本期要求可运行可取证 |
| 替换 DefaultAgentRuntime | 破坏既有对话回归与守门链路 |
| 在 ChatController 里 if-else 硬编码 | 逻辑不可测、绕过 ToolRegistry 默认拒绝 |

## 后果

- 正面：三项任务可在单机 local 通道全链路演示；RDMP 零改动；工具可被 `/admin/tools` 列举。
- 负面 / 风险：意图解析为关键词规则，无法覆盖所有自然语言变体（未命中时回退通用对话，不误执行）；审批人校验是软约束（演示环境无鉴权，口径不变）。
- 需要人工复核的点：对话发起的写操作（新增/审批）在演示环境无鉴权，生产启用前必须接真实鉴权并把 WRITE 工具纳入审批流。

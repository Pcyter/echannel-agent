# 迁移前行为基线（双运行时拆分前）

> 记录 `graph-agentscope-a2a-split` 实施前 `echannel-agent-app` 的对话行为契约，作为「抽出独立 AgentScope 服务」后的回归对照。
> 基线对应 commit `dc02ffb`（`agentscope-thinking-display` 已归档），基线校验于 Boot 4.2.1 / Spring Cloud 2026.0.1 升级后（任务 1.3），全量单测 **37 类 / 185 例 / 0 失败**。

## 1. 接口与传输

| 项 | 事实 |
| --- | --- |
| 同步入口 | `POST /api/v1/chat`，经网关 `/api/agent/api/v1/chat`；响应体 `ApiResponse<ChatResponse>` |
| 流式入口 | `POST /api/v1/chat/stream`，`text/event-stream`；响应头 `Cache-Control: no-cache`、`X-Accel-Buffering: no` |
| SSE 帧 | `thinking`（`{seq,phase,summary,elapsedMs}`）、`result`（`ChatResponse` 与 `/chat` 的 `data` 同构）、`error`（`{message,traceId}`）；心跳为注释帧，间隔 15 秒 |
| 超时 | 流式 emitter = `agent.dialogue.timeout-seconds`（默认 180，收敛 `[30,600]`）+ 30s；运行时内部超时同 `timeout-seconds` |
| 幂等 | 显式传 `X-Task-Id` 时以 `(X-User-Id, sessionId, X-Task-Id)` 复用已完成轮次结果；缺省 `X-Task-Id` 不启用幂等 |
| 头透传 | `X-Trace-Id` / `X-Task-Id` / `X-User-Id`；缺省由 `TraceIdFilter` 生成 |
| 网关 | `/api/agent/**` 令牌桶限流 10 / 5 rps，仅 POST 计数；SSE 长连接按流透传 |

## 2. 五类场景的响应契约

### 2.1 普通问答（无需工具）

- `POST /api/v1/chat` → `text` 为自然回答；`status=COMPLETED`；`degraded=false`；`clarification` 缺省。
- `steps` 为中文动作摘要（如「理解你的需求」「组织回答」），每条 ≤20 汉字、最多 5 条、不含内部工具标识与原始入参。
- `/chat/stream` → 先收 `thinking`（`UNDERSTAND` 起步），末帧 `result` 的 `text`/`status`/`steps` 与同步接口语义一致；纯问答不出现 `ACT` / `OBSERVE` 阶段。

### 2.2 工具执行（授权后）

- `allowedTools` 显式包含目标 WRITE 工具时才执行；`READ_ONLY` 默认放行。
- 执行成功 → `status=COMPLETED`、`evidence` 含来源与脱敏片段；`steps` 末条为该工具的中文动作名。
- `/chat/stream` → 阶段序列覆盖 `UNDERSTAND` → `PLAN` → `ACT` → `OBSERVE` → `ANSWER`，`ACT` 摘要取工具的中文动作名，不含 `rdmp_*` 等内部标识。

### 2.3 澄清（必填字段缺失）

- `status=NEEDS_CLARIFICATION`；`clarification.fields` 给出中文字段名（最多 3 项），`clarification.prompt` 为一句可照做的追问。
- `steps` 末条说明在等用户确认哪类信息，不出现「思考轮次」「终止原因」等内部措辞。
- `/chat/stream` → 以 `result` 帧结束（非 `error` 帧），`clarification` 字段随结果同构返回。

### 2.4 未授权（写工具被拒）

- 未在 `allowedTools` 中列出的 WRITE 工具 → 不执行、无任何业务写入。
- `degraded=true`、`degradeReason="需要授权"`、`text` 含「需要先授权」等可读中文；不出现异常类名、工具内部标识或原始入参。
- `/chat/stream` → 先推已发生的 `thinking` 帧，末帧为 `result`（`degraded=true`），不是 `error` 帧。

### 2.5 降级（模型通道异常 / 输出截断 / 空回答）

- `degraded=true`、`status=DEGRADED`；`degradeReason` 与 `text` 为可读中文，`text` 含 `traceId`。
- 上游异常原文、异常类名、主机地址不进入响应；手机号等敏感值在 `text` 中脱敏（如 `138****5678`）。
- `/chat/stream` → 先推已发生的 `thinking` 帧，末帧为 `result`（`degraded=true`），连接正常结束不悬挂。

## 3. 记忆与守门

| 项 | 事实 |
| --- | --- |
| 会话存储 | `SessionStore`（`memory` / `redis`），Redis 编码保持 v1 兼容；槽位由 `DialogueSlots` 承载，跨轮继承 |
| 历史写入 | `ConversationHistoryStore`（Redis），每轮追加用户输入 + 助手快照；写入失败只告警，不改变本轮结果 |
| 续问恢复 | 会话过期时用历史消息与末轮槽位重建；历史不可用按空历史继续 |
| 模型出口 | 唯一入口 `GuardedModelGateway`（出网检查、脱敏、审计、L2 拦截）；AgentScope 适配经 `AgentScopeModelAdapter` 回到该网关 |
| 授权 | 工具经 `AuthorizingAgentTool` + `ToolRegistry.require`，WRITE 默认拒绝；被拒与失败均不落到用户面前 |

## 4. 已知偏差（迁移前既有，迁移后按目标行为收敛）

1. **客户端断连可能被记为「模型通道异常」**：`ChatStreamController.send()` 的写帧失败被包装为 `IllegalStateException`，经 `doOnNext` 冒泡后被运行时的 `catch (RuntimeException)` 吞成降级 reply，进而写入会话历史与幂等缓存；若用户再以同一 `X-Task-Id` 重试，会命中这条「降级」缓存而拿不到真实结果。触发依赖时序（断连需在模型运行中被下一次 `send` 发现）。
2. **`steps` 条数上限在多工具场景可达 6 条**：`ThinkingRecorder.emit()` 对 `ANSWER` 阶段不做上限拦截，同步路径（`sink == null`）阈值 5 条、流式路径阈值 4 条，多工具时同步可达 5 + ANSWER = 6 条，超出「最多 5 条」口径，且流式与同步条数不一致。
3. **前端流式超时写死 210 秒**：未跟随后端 `agent.dialogue.timeout-seconds` 变化，后端调大超时后前端会先断开，落入偏差 1 的路径。
4. **幂等缓存为进程内 `ConcurrentHashMap`**：仅在命中时清理过期项，未命中的过期条目不回收；多实例部署不共享。

## 5. 回归对照口径

迁移后以下项 SHALL 与本文一致：`/api/v1/chat` 的 12 个字段与语义、`/chat/stream` 的三帧协议与幂等语义、五类场景的 `status`/`degraded`/`steps`/`clarification` 取值、记忆与守门边界。偏差 1~4 在本变更中按「传输层失败与业务失败分层」「统一 steps 上限」「超时随配置」「幂等存储与清理」四条分别收敛，收敛后的行为以 `openspec/specs/` 为准。

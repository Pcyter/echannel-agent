# Proposal: 采用 HarnessAgent 承载长期运行工程能力

## Why

当前 `AgentScopeDialogueRuntime` 直接使用裸 `ReActAgent`，每轮现建 agent、以 `RuntimeContext.empty()` 调用，对话上下文靠 `toMessages` 从 `SessionStore` 手工截取最近 `historyRounds×2` 条，`RedisSessionStore` 超过 64KB 即裁剪到 10 条；跨进程恢复、上下文有界压缩、计划与复核、子任务委派、执行隔离等长期运行能力均缺失。AgentScope Java 2.0 官方推荐在 `ReActAgent` 之上使用 `HarnessAgent`，把工作区、Plan Mode、子 Agent、沙箱、状态持久化与压缩打包进同一 builder；本项目应全量接纳这些工程能力，同时保证既有授权闸门、守门网关、`RdmpClient` 唯一写出口与用户可见文案边界不被穿透。

## What Changes

- **运行时升级为 HarnessAgent**：`buildAgent` 从 `ReActAgent.builder()` 切到 `HarnessAgent.builder()`，保留工作区工具、`.enablePlanMode()`、子 Agent（含内置 `general-purpose`）与 `.filesystem(DockerFilesystemSpec)` 沙箱，不关闭这些自动注入能力；容器化部署通过环境变量 `AGENTSCOPE_WORKSPACE` 指定工作区种子目录。
- **授权闸门从构造注入升级为逐调用上下文**：`allowedTools`、`ToolContext`、`ToolRunRecorder` 改由 `RuntimeContext` 传递；同时以 `PermissionContextState` 注册默认 `DENY` 规则并继承给子 Agent，确保 `general-purpose` 子 Agent、Plan Mode 与沙箱工具面不绕过 `AuthorizingAgentTool` 的默认拒绝与 4 工具白名单；禁用 `PermissionMode.BYPASS`，无人值守仅允许 `DONT_ASK`。
- **状态单一源与分布式底座**：实现基于 `SessionData.attributes` 的 `AgentStateStore`，与既有 `(userId, sessionId)` 复合键、TTL 和 `memory`/`redis` 两种存储同源；沙箱按 `IsolationScope.SESSION` 隔离，配合 `RedisSnapshotSpec` 与 `RedisDistributedStore` 提供跨副本快照与执行锁；`toMessages` 改为只传本轮输入，历史由 `AgentState` 恢复，开启 `compaction` 与 `toolResultEviction` 替代硬截断。
- **沙箱产物不出容器**：不配置 `artifactDeliveryTarget`，不注册 `deliver_artifact`；业务写入仍唯一经 `RdmpClient`，沙箱仅承载文件与命令隔离执行。
- **Plan Mode / 子 Agent 与同步流式链路适配**：`RuntimeContext` 透传 `userId`/`sessionId` 及 `X-Task-Id` 追踪；短任务强制同步并有界等待，后台任务由 `PendingTurn` 承接；`ThinkingRecorder` 按事件 `source` 过滤并映射为面向用户的中文阶段摘要，屏蔽内部工具名与子 Agent 标识。
- **依赖与版本门槛**：父 POM 引入 `io.agentscope:agentscope-harness:${agentscope.version}`，实施前须验证私服对 `2.0.5` 及沙箱后端的可用性；模型通道仍只走 `AgentScopeModelAdapter` → `GuardedModelGateway`，不引 `agentscope-extensions-model-*`。
- 非 **BREAKING**：`/api/v1/chat`、`/api/v1/chat/stream`、Graph 委托入口、`agent.runtime.mode=embedded|a2a` 开关与 RDMP REST 契约均不变；既有 v1/v2 Redis 会话编码继续可读。

## Capabilities

### New Capabilities

- `harness-agent-runtime`: 全量启用 HarnessAgent 的工作区、Plan Mode、子 Agent、沙箱、状态持久化与上下文压缩时，与项目授权、守门、写出口及文案边界共存的行为契约。

### Modified Capabilities

- `agent-dialogue-memory-reasoning`: 规划上下文由 Harness `AgentState` 恢复并压缩，运行时以 `RuntimeContext` 承载 `(userId, sessionId)`，历史与槽位仍与既有 `SessionStore` 同源且跨进程一致。
- `rdmp-dialogue-tool-calling`: 写工具默认拒绝与 4 工具白名单在子 Agent、Plan Mode、沙箱与工作区工具面下仍然成立，授权判定按调用上下文生效而非按 agent 实例构造生效。
- `chat-thinking-progress`: 子 Agent 与 Plan Mode 产生的流式事件按来源分级过滤并映射为中文摘要，不泄露内部工具名、提示词与原始入参。

## Impact

- **模块**：`echannel-agent-runtime` 主改造（`dialogue` 包、`session` 包、新增 `AgentStateStore` 与沙箱/工作区配置）；`echannel-agent-core` 按需扩展 `RuntimeContext` 载体与权限常量；`echannel-agent-app` 仅在流式事件契约回归时联动验证。
- **依赖**：父 POM 与 runtime 模块新增 `agentscope-harness`（含 `DockerFilesystemSpec`、`RedisDistributedStore`、`RedisSnapshotSpec` 所需传递依赖），版本与 `agentscope-core` 对齐；不改模型扩展依赖策略。
- **配置**：新增 `agent.harness.*`（工作区路径、沙箱镜像与隔离范围、压缩阈值、Plan Mode、快照/锁）、`AGENTSCOPE_WORKSPACE` 环境变量；复用既有 Redis 连接但另设状态/快照/执行锁键前缀与 TTL。
- **部署**：沙箱需 Docker daemon 或兼容后端；镜像须满足 POSIX 工具链契约（如 `ubuntu:24.04`，禁用 `alpine`/distroless）；多副本必须配置分布式 `AgentStateStore` 与非 `NoopSnapshotSpec` 快照。
- **测试**：`AgentScopeDialogueRuntimeTest`、`DialogueMemoryIntegrationTest`、`AuthorizingAgentToolTest`、`ChatStreamControllerTest`、A2A 委托回归与 `scripts/e2e-smoke.ps1`；新增子 Agent 授权穿透、Plan Mode 只读继承、沙箱产物不外泄、跨副本恢复四项专项测试。

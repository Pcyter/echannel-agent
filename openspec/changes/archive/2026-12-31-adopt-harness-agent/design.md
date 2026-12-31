# Design

## Context

当前 `AgentScopeDialogueRuntime`（`echannel-agent-runtime`）用 `ReActAgent.builder()` 每轮现建 agent，以 `RuntimeContext.empty()` 调用 `streamEvents(toMessages(...))`；对话历史由 `SessionStore`（`memory` / `redis`）读取并按 `historyRounds×2` 截取，`RedisSessionStore` 单值超 64KB 时裁到 10 条。`AuthorizingAgentTool` 在构造时注入 `allowedTools`、`ToolContext` 与 `ToolRunRecorder`；模型通道统一经 `AgentScopeModelAdapter` → `GuardedModelGateway`，业务写入唯一出口为 `RdmpClient`。运行时以 `agent.runtime.mode=embedded|a2a` 区分本地执行与 A2A 委托，Graph 委托最终也回到本运行时的 `invokeStream`。

约束来自既有规格与规约：写工具默认拒绝（4 工具白名单）、出网守门与脱敏、阶段事件不泄露内部命名、`(userId, sessionId)` 复合键隔离、模块单向依赖 `common → core → 服务`、Java 类型引用一律经 import。设计动机见 `proposal.md`。

## Goals / Non-Goals

**Goals:**
- 全量启用 HarnessAgent 的工作区工具、Plan Mode、子 Agent 与沙箱能力，不关闭其自动注入。
- 让上述能力在授权、守门、唯一写出口与文案边界上不产生旁路。
- 统一运行时状态与既有会话存储生命周期，支持上下文有界压缩与跨副本恢复。

**Non-Goals:**
- 不改 `/api/v1/chat`、`/api/v1/chat/stream`、Graph 委托协议与 RDMP REST 契约。
- 不引入 AgentScope 的模型厂商扩展，不让运行时直连模型。
- 不在本变更中实现管理台、技能市场或远程子 Agent 服务。

## Decisions

### D1 依赖与版本门槛

父 POM 增加 `io.agentscope:agentscope-harness:${agentscope.version}`（当前 `2.0.5`），runtime 模块改引 harness（其传递依赖已含 `agentscope-core`）；模型仍传 `AgentScopeModelAdapter`，不引入 `agentscope-extensions-model-*`。**前置门槛**：先执行 `mvn dependency:get` 验证私服对 `agentscope-harness:2.0.5`、`DockerFilesystemSpec` 与 `RedisDistributedStore` 所需构件的代理；官方 quickstart 文档口径为 `2.0.4`，若 `2.0.5` 未代理则先由运维补代理或对齐版本，不做离线分叉。备选方案是继续裸 `ReActAgent` 并手写等价于 Harness 的能力，已否决：维护成本高且与官方升级方向背离。

### D2 授权边界从构造注入升级为逐调用上下文（核心决策）

`AuthorizingAgentTool` 不再在构造时写死 `allowedTools` / `ToolContext` / `ToolRunRecorder`，改由每次调用的 `RuntimeContext` 读取；运行时在 `invokeStream` 入口把这三项连同 `userId`、`sessionId`、`X-Task-Id` 写入 `RuntimeContext`。同时用 `PermissionContextState` 按 `(userId, sessionId)` 注册默认 `DENY` 规则，覆盖三个写工具与宿主侧 `execute` 的越权路径；子 Agent 继承父级 `DENY` 规则，`PermissionMode.BYPASS` 禁用，无人值守仅允许 `DONT_ASK`（ASK 转 DENY）。

- **为什么不只用 `tools.json` 的 `allow`**：`allow` 在全部工具注册完成后应用，会把 Harness 内置的 `read_file`/`execute`/`agent_spawn`/`plan_*` 一并过滤，与「不关掉自动注入能力」冲突；且它无法按请求区分授权。
- **为什么不依赖子 Agent 独立包装**：内置 `general-purpose` 由框架构建，无法注入项目自定义包装器；`PermissionContextState` 的 `DENY` 继承是覆盖它的唯一可靠手段。
- 4 个 `DIALOGUE_TOOLS` 的业务目录白名单仍在工具注册阶段固定，模型幻觉工具名照旧拒绝。

### D3 状态单一源与 `AgentStateStore`

实现基于 `SessionData.attributes` 的 `AgentStateStore`（`save/get/exists/delete/listSessionIds`），把序列化后的 `AgentState` 与沙箱元数据存入既有键 `nxch:agent:session:<userId>:<sessionId>` 的属性槽，TTL 沿用 `agent.session.ttl-minutes`。这样槽位、历史、运行时状态、沙箱句柄共享同一生命周期与 SEC-01 复合键隔离，`memory` / `redis` 两种存储与 v1/v2 编码兼容继续成立。

- **备选**：默认 `JsonFileAgentStateStore`（多副本状态漂移，否决）；`RedisAgentStateStore` 独立键（与 `SessionStore` 两套 TTL 与清理口径，否决）。
- `toMessages` 改为只传本轮重放后的输入，历史由 `AgentState` 自动恢复；开启 `compaction`（`triggerMessages≈20`、`keepMessages≈10`，对齐 `historyRounds=10`）与 `toolResultEviction`，替代 64KB 硬截断。`SessionStore` 仍保留给 `DialogueSlots` / `DialogueIntent` / `PendingTurn` 与对话历史落盘。

### D4 工作区与内容治理

`.workspace(...)` 由 `AGENTSCOPE_WORKSPACE` 环境变量或 `agent.harness.workspace` 指定，宿主只放只读种子（`AGENTS.md`、`knowledge/`、`subagents/*.md`），运行时产物落沙箱或远端后端。`tools.json` 不设 `allow`，仅用 `deny` 精确屏蔽少数高危项；`agent_generate` 保持默认关闭并显式禁用。`AGENTS.md` / `MEMORY.md` 的变更纳入配置审计；长期记忆若沉淀需求数据须先经 `agent.guard` 脱敏与分级检查，否则通过 `disableMemoryHooks()` 只保留压缩与会话日志。

### D5 Plan Mode、HITL 与超时

开启 `.enablePlanMode()` 与 `.enableTaskList()`，**不开** `allowShellInPlanMode()`（shell 按工具名放行，无法区分读写）。`plan_exit` 的 HITL 复用权限系统 ASK：同步流式链路采用 `PermissionMode.DONT_ASK`，未获显式确认的写操作直接降级为「需要授权」文案，与 `PendingTurn` 的续跑口径一致；不启用 `BYPASS`。现有 `.timeout(timeout).blockLast(timeout)`（默认 180s）不足以覆盖「规划 → 确认 → 执行」，短任务在 `RuntimeContext` 中传 `AgentSpawnTool.CTX_FORCE_SYNC=true` 与有界超时，长任务由 `PendingTurn` 承接后台 `task_id`，并在下一轮经反向通知获取结果；后续可用 `prepareRun` + `runId` 句柄补强取消/中断。

### D6 子 Agent 声明与只读继承

保留内置 `general-purpose`，并在 `workspace/subagents/` 声明业务专用子 Agent：显式限定 `tools` 只读白名单、`steps` 上限、`workspace.mode=isolated`、`inheritParentPermissions=true`、`expose_to_user=false`。官方 Plan Mode 与子 Agent 两页对「子 Agent 是否自动继承 Plan Mode 只读限制」口径冲突，按保守假设处理——不依赖自动继承，一律在 spec 中显式限定只读工具集。子 Agent 不再嵌套 spawn（框架已强制叶子与 3 层上限），远程子 Agent 与 `agent_generate` 不在本变更启用。

### D7 沙箱隔离与分布式部署

`.filesystem(new DockerFilesystemSpec().image("ubuntu:24.04").isolationScope(IsolationScope.SESSION).snapshotSpec(redisSnapshotSpec))`，镜像须满足 POSIX 工具链契约（`sh`、`tar`、`base64`、GNU `stat`、`grep -rHnF`、`find`；禁用 `alpine` / distroless）。**不配置 `artifactDeliveryTarget`**，框架不注册 `deliver_artifact`，沙箱产物无法离开容器，业务写入仍唯一经 `RdmpClient`。多副本通过 `distributedStore(RedisDistributedStore)` 一次注入分布式 `AgentStateStore` + `RedisSnapshotSpec` + `RedisSandboxExecutionGuard`（`SET NX PX` 执行锁），状态键与 `nxch:agent:session:` 分前缀、同 TTL 管理；`userId` 必须透传，避免沙箱从 `USER` 静默降级到 `SESSION` 之外的共享范围。

### D8 流式事件与文案映射

`HarnessAgent.streamEvents` 与现有 `ReActAgent` 共用 `AgentEvent` 契约，`ThinkingRecorder` 基本可复用。开启子 Agent 后父流会收到 `event.getSource()` 非空的转发事件（格式 `parentSessionId/agentId/subagentSessionId`）；`ThinkingRecorder` 按来源分级过滤，只把业务阶段映射为 `UserFacingText` 的中文动作名，屏蔽 `plan_write`、`read_file`、`execute`、shell 命令、沙箱路径与子 Agent 标识，保证 `steps` 与阶段事件同源且不泄密。

### D9 灰度与回滚

沿用 `agent.runtime.mode=embedded|a2a` 决定运行位置；新增 `agent.harness.mode=harness|legacy`（默认 `harness`，仅作紧急回滚开关，不作为长期双实现），`legacy` 分支保留既有 `ReActAgent` 装配。沙箱后端不可达时按 `harness-agent-runtime` 规格诚实降级，不回退到宿主 `sh -c` 执行。

## Risks / Trade-offs

- **[私服不代理 `agentscope-harness:2.0.5` 或其传递依赖]** → D1 的 `dependency:get` 作为 tasks 第一项，未通过则停在门槛并转运维补代理，不修改业务代码绕过。
- **[子 Agent / Plan Mode 穿透写授权]** → D2 双层防守（`RuntimeContext` 授权 + `PermissionContextState` 默认 `DENY` 继承）+ 专项穿透测试；禁用 `BYPASS`。
- **[工作区与长期记忆成为免发版改人格的入口]** → 宿主种子只读、变更纳入审计；`MEMORY.md` 未过 `agent.guard` 脱敏前关闭记忆 hooks。
- **[沙箱执行与快照带来资源与延迟开销]** → `IsolationScope.SESSION` + `RedisSnapshotSpec` + 有限实例超时；会话 TTL 到期同步清理快照与执行锁；失败诚实降级。
- **[多副本状态或沙箱句柄漂移]** → D3 + D7 的分布式状态、远端快照与执行锁三件套；跨副本恢复专项测试。
- **[Plan Mode 与子 Agent 文档口径冲突]** → D5/D6 按保守假设配置，不依赖自动只读继承。
- **[超时与 HITL 导致流式连接悬挂]** → `DONT_ASK` 即时降级 + `CTX_FORCE_SYNC` 有界等待 + `PendingTurn` 续跑；保留最终结果事件必达。

## Migration Plan

1. **P0 门槛与最小切换**：验证依赖；切 `HarnessAgent.builder()` 并传入完整 `RuntimeContext`；完成 D2 授权上下文化；`agent.harness.mode=legacy` 可一键回退；跑 `AgentScopeDialogueRuntimeTest`、`AuthorizingAgentToolTest`、`DialogueMemoryIntegrationTest`、`scripts/e2e-smoke.ps1` 与 newland profile 三段对话。
2. **P1 能力全量开启**：接入 D3 状态单一源与 compression、D4 工作区、D5 Plan Mode、D6 子 Agent、D7 沙箱与分布式底座；补事件过滤、超时/HITL、跨用户隔离、授权穿透、沙箱不外泄与跨副本恢复专项测试；先在单副本灰度验证再上多副本。
3. **P2 收敛**：按运行指标调压缩阈值、沙箱镜像与快照后端；评估是否开启脱敏后的长期记忆与 `prepareRun` 取消句柄。
4. **回滚**：`agent.harness.mode=legacy` 回退到裸 `ReActAgent`，既有 `SessionStore` 槽位与历史仍可读；若状态写入格式不兼容，按 `SessionData.attributes` 中的版本字段忽略新增属性。

## Open Questions

- 沙箱后端在生产环境选 Docker daemon、Kubernetes agent-sandbox 还是托管后端（E2B / AgentRun），取决于基础设施就绪情况；三种后端对业务代码等价，按部署阶段确定即可。
- 后台子 Agent 结果是继续沿用 `PendingTurn` 文本续跑，还是将来引入 `prepareRun` + 前端取消按钮，属 P2 交互演进，不影响本变更契约。

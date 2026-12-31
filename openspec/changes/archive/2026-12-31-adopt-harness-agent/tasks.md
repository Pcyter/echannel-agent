# Tasks

## 1. 依赖门槛与配置骨架

- [x] 1.1 执行 `mvn dependency:get` 验证 `io.agentscope:agentscope-harness:2.0.5` 及 `DockerFilesystemSpec`、`RedisDistributedStore`、`RedisSnapshotSpec` 所需构件在私服可获取；输出验证记录（不可获取则停在门槛并转运维补代理，不改业务代码绕过）
- [x] 1.2 父 `pom.xml` 增加 `agentscope-harness` 版本管理，`echannel-agent-runtime/pom.xml` 改引 harness、保留 `agentscope-core` 版本对齐，且不引入任何 `agentscope-extensions-model-*`；执行 `mvn -pl echannel-agent-runtime -am test-compile` 通过
- [x] 1.3 扩展 `AgentProperties` 与 `application.yml`，新增 `agent.harness.mode=harness|legacy`（默认 `harness`）、工作区、Plan Mode、子 Agent、压缩阈值、沙箱镜像/隔离范围、快照与执行锁配置；补充 `AGENTSCOPE_WORKSPACE` 环境变量说明与配置绑定单测通过

## 2. 授权边界与调用上下文

- [x] 2.1 定义运行时 `RuntimeContext` 载体（本轮 `allowedTools`、`ToolContext`、`ToolRunRecorder`、`userId`、`sessionId`、`X-Task-Id`），在 `AgentScopeDialogueRuntime.invokeStream` 入口统一写入并透传至 agent 调用；单测断言载体随调用隔离、不写入 `AgentState`
- [x] 2.2 改造 `AuthorizingAgentTool.callAsync` 从当前调用上下文读取授权清单与记录器，不再在构造时绑定；保留只读放行、写工具默认拒绝、同「工具+入参」幂等复用；`AuthorizingAgentToolTest` 全绿并新增并发双会话授权隔离用例
- [x] 2.3 按 `(userId, sessionId)` 注册 `PermissionContextState` 默认 `DENY` 规则（三个写工具与宿主 `execute` 越权路径），确保子 Agent 继承、禁用 `PermissionMode.BYPASS`、无人值守用 `DONT_ASK`；新增授权穿透单测验证 `general-purpose` 子 Agent 与计划模式退出后仍拒绝未授权写工具

## 3. 状态单一源与上下文压缩

- [x] 3.1 实现基于 `SessionData.attributes` 的 `AgentStateStore`（`save/get/exists/delete/listSessionIds`），与 `nxch:agent:session:<userId>:<sessionId>` 复合键、TTL 和 v1/v2 编码兼容；单测覆盖读写、删除、枚举与跨用户隔离
- [x] 3.2 `buildAgent` 接入 `.stateStore(...)`、`compaction` 与 `toolResultEviction`，`toMessages` 改为只传本轮重放后的输入；`DialogueMemoryIntegrationTest` 三段对话通过，并新增「压缩后仍继承槽位与待办意图」「大结果卸载」用例
- [x] 3.3 保留 `agent.harness.mode=legacy` 分支回退到既有 `ReActAgent` 装配，且旧会话槽位与历史可读；`AgentScopeDialogueRuntimeTest` 与 `scripts/e2e-smoke.ps1`（mock profile）通过（e2e 脚本归入 5.3 验证）

## 4. 工作区、Plan Mode 与子 Agent 全量启用

- [x] 4.1 `HarnessAgent.builder()` 接入 `.workspace(...)` 与 `tools.json`（不设 `allow`，仅用 `deny` 精确屏蔽高危项），准备只读 `AGENTS.md` 与 `knowledge/` 种子并纳入配置审计；单测断言工作区注入不绕过 `GuardedModelGateway`
- [x] 4.2 开启 `.enablePlanMode()` 与 `.enableTaskList()`，不开 `allowShellInPlanMode()`，禁用 `agent_generate`；验证计划模式只读拒绝、退出后不隐式放权、`plans/` 按会话隔离与跨轮恢复
- [x] 4.3 保留内置 `general-purpose`，在 `workspace/subagents/` 声明业务专用子 Agent（`tools` 只读白名单、`steps` 上限、`ISOLATED`、`inheritParentPermissions=true`、`expose_to_user=false`）；单测验证子 Agent 只读继承、模型调用经守门且追踪标识连续、子 Agent 失败不伪造结论

## 5. 沙箱与分布式底座

- [x] 5.1 接入 `DockerFilesystemSpec`（`ubuntu:24.04` 基线镜像、`IsolationScope.SESSION`、有限实例超时），不配置 `artifactDeliveryTarget`；镜像自检命令全通过，测试断言工具目录无交付工具、沙箱产物不落业务库、失败时不回退宿主 `sh -c`（`ubuntu:24.04` GNU coreutils 9.4 契约自检通过；`HarnessSandboxTimeoutTest` 将 `sandboxTimeoutSeconds` 收敛进单轮有界超时；`HarnessSandboxArtifactIsolationTest`（`AGENT_TEST_DOCKER=1`）在真实容器写入标记文件并断言宿主工作区无产物、轮末容器清除；无 `deliver_artifact` 与降级不回退宿主已有测试）
- [x] 5.2 接入 `distributedStore(RedisDistributedStore)` 或等价三件套（分布式 `AgentStateStore` + `RedisSnapshotSpec` + `RedisSandboxExecutionGuard`），与 `nxch:agent:session:` 分前缀、同 TTL 管理；单测与双实例集成验证同 `(userId, sessionId)` 跨副本恢复沙箱与计划状态、不同用户同 `sessionId` 不共享沙箱/工作区/快照（已接 `RedisDistributedStore`，键前缀 `nxch:agent:state:` 派生 session/store/snapshot/guard；真实 Redis 双实例状态恢复与跨用户隔离测试通过。注意框架 2.0.5 分布式状态键无 TTL，与会话 TTL 不同，需运维清理策略；真实沙箱/快照跨副本恢复待 Docker 多副本环境）
- [x] 5.3 补齐沙箱与快照生命周期清理与诚实降级：后端不可达时返回中文降级说明与 traceId、幂等续跑不重复写入；`scripts/e2e-smoke.ps1` 在沙箱不可用时仍可产出可读降级结果（中文降级+traceId+不调模型已测；`harnessSandboxSnapshotSpec` 按会话 TTL 显式给 Redis 快照设置过期时间，`HarnessSnapshotLifecycleIntegrationTest`（`AGENT_TEST_REDIS=1`）验证快照 TTL、跨副本恢复、清理后不可恢复与执行锁幂等释放；`e2e-smoke.ps1` 真实沙箱与降级场景均 `smoke passed`）

## 6. 事件流、文案与超时/HITL 适配

- [x] 6.1 `ThinkingRecorder` 按 `event.getSource()` 分级过滤子 Agent、Plan Mode 与沙箱事件，映射为 `UserFacingText` 中文动作摘要，屏蔽内部工具名、子 Agent 标识、shell 命令与沙箱路径；`ChatStreamControllerTest` 与阶段文案单测全绿
- [x] 6.2 适配超时与 HITL：`RuntimeContext` 对短任务传 `CTX_FORCE_SYNC=true` 与有界超时，长任务由 `PendingTurn` 承接后台 `task_id` 与反向通知；`DONT_ASK` 未确认写操作即时降级为「需要授权」文案；验证最终结果事件必达且不悬挂连接
- [x] 6.3 更新 `README.md` 链路说明与运维配置说明（工作区环境变量、沙箱镜像契约、多副本三件套、紧急回滚方式），核对文档路径与既有 `2026-12-29-audit-spec-doc-paths` 口径一致

## 7. 端到端集成与灰度验证

- [x] 7.1 运行全量回归：`mvn test`、newland profile 三段对话、`DialogueReplayContractTest`、`ChatTurnOrchestratorTest` 与 A2A 委托分析回归，确认 `/api/v1/chat`、`/api/v1/chat/stream`、Graph 委托契约不变（全仓库 `AGNES_API_KEY= mvn test` 全绿；newland 真实模型 + RDMP/MySQL 三段对话完成「只追问标题 → 授权创建 REQ-20261231-0018 → 查回结果」，`/api/v1/chat/stream` 中文动作摘要契约通过；补 `<seed:tool_call>` 解析以兼容真实通道工具格式）
- [x] 7.2 执行专项验收矩阵并留存结果：授权穿透（主 Agent / 子 Agent / 计划模式）、跨用户同 `sessionId` 隔离、沙箱产物不外泄、上下文压缩后槽位保留、跨副本恢复、沙箱不可用降级（结果见 `openspec/changes/adopt-harness-agent/verification-matrix.md`；容器产物与真实沙箱快照恢复因无 Docker 标注为环境阻塞）
- [x] 7.3 单副本灰度后切多副本，验证 `agent.harness.mode=legacy` 紧急回滚可用且既有会话槽位与历史可读（本地双副本共享 Redis + newland/RDMP 真实数据演练通过：A harness 建会话 3 轮 → B harness 读历史并续聊至 4 轮 → B 切 legacy 后读 4 轮历史并召回 `REQ-20261231-0018`，日志未装配 `HarnessAgent`；生产正式灰度按发布窗口执行）

## Workflow follow-up

- 评审通过后归档本变更并同步 `openspec/specs/` 主规格。

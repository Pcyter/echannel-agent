# `adopt-harness-agent` 专项验收矩阵

执行日期：2026-12-30 / 2026-12-31 补验。Maven 配置：`-s E:/dev/apache-maven-3.8.2/conf/settings-aliyun.xml`。
全量回归：`AGNES_API_KEY= mvn -s E:/dev/apache-maven-3.8.2/conf/settings-aliyun.xml test` → `BUILD SUCCESS`（common/core/runtime/app/rdmp/gateway/graph 全绿；runtime 203 项、app 43 项、rdmp 40 项、gateway 28 项、graph 91 项）。
说明：`RequirementDecompositionLiveChannelTest.realChannelProduces...` 依赖 agnes 真实额度，当前上游返回 429「今日文本额度已用完」，故以 `AGNES_API_KEY=` 跳过；全仓库其余测试均执行通过。

| 验收项 | 结果 | 依据 | 备注 |
| --- | --- | --- | --- |
| 授权穿透（主 Agent / 子 Agent / 计划模式） | 通过 | `HarnessPermissionPolicyTest`、`AuthorizingAgentToolTest`、`HarnessPlanModeIntegrationTest`、`HarnessWorkspaceAssemblyTest` | 写工具默认 DENY；`plan_exit` 仅退出计划不改授权；退出后未授权写降级为「需要授权」，零写入；reviewer 声明只读白名单与 `inheritParentPermissions=true` |
| 跨用户同 `sessionId` 隔离 | 通过 | `HarnessWorkspaceAssemblyTest.workspaceIsIsolatedPerUserAndSession`、`SessionBackedAgentStateStoreTest`、`RedisDistributedStoreIntegrationTest` | 工作区按 `(userId, sessionId)` 编码子目录；`AgentState` 与 Redis 分布式状态均按复合键隔离 |
| 沙箱产物不外泄 | 通过 | `HarnessWorkspaceAssemblyTest`、`HarnessSandboxArtifactIsolationTest`（`AGENT_TEST_DOCKER=1`） | 断言无 `deliver_artifact`；真实 `ubuntu:24.04` 容器内写入标记文件，宿主工作区无产物，轮末容器清除 |
| 上下文压缩后槽位保留 | 通过 | `HarnessCompactionIntegrationTest.compactionKeepsRecentContextAndSlotRecall`、`DialogueMemoryIntegrationTest` | 3 条触发压缩后 7 轮上下文收敛且关键 `REQ` 编号可召回；三段对话通过 |
| 跨副本恢复 | 通过 | `RedisDistributedStoreIntegrationTest`、`HarnessSnapshotLifecycleIntegrationTest`（`AGENT_TEST_REDIS=1`）、`HarnessDistributedAssemblyTest` + 本地双副本演练 | 双实例验证状态/计划模式恢复、快照 TTL 与跨副本恢复、跨用户隔离、执行锁幂等释放；双副本真实 newland + Redis 会话历史与续聊通过 |
| 沙箱不可用降级 | 通过 | `HarnessSandboxUnavailableTest`、`HarnessWorkspaceGuardIntegrationTest`、`scripts/e2e-smoke.ps1` | 中文降级说明 + traceId + 零模型调用，不回退宿主 shell；所有模型调用经 `GuardedModelGateway` 且审计 trace 连续；e2e 脚本可输出可读降级结果且不误判 L2 断言 |

## 代码与契约回归

- `DialogueReplayContractTest`（2）、`ChatTurnOrchestratorTest`（6）、`ChatStreamControllerTest`（7）、`AgentApplicationTests`（1）全绿；Graph A2A 委托分析（`A2aGraphEndpointTest`、`A2aRequirementAnalysisDelegatorTest`）全绿。
- `ThinkingRecorderSourceFilterTest` 验证 `event.getSource()` 非空事件折叠为单条中文摘要，不泄漏子 Agent 标识、内部工具名、shell 命令或沙箱路径，且子 Agent 结果不覆盖主 Agent 回复。

## 本地真实环境演练（2026-12-30 补验）

- **发现并修复生产缺陷**：本地 harness + Redis 会话运行暴露 `ChatTurnOrchestrator.finish` 用 `prepare` 时的旧 `SessionData` 写回，覆盖了 Harness 在 agent 执行期间落盘的 `harness.agent_state.agent_state`，会导致 Redis 会话下跨轮恢复与压缩失效。已加 `mergeRuntimeAttributes` 合并运行时属性，新增 `ChatTurnOrchestratorTest.harnessRuntimeAttributesSurviveFinishWriteBack`；重启实例实测 Redis 会话值 `HARNESS_STATE_SAVED=True`。
- **legacy 紧急回滚演练**：同一 Redis 会话先由 harness 模式写入，再以 `AGENT_HARNESS_MODE=legacy` 重启；日志确认未装配 `HarnessAgent`，`GET /api/v1/conversations/sess-rollback-fixed` 历史可读，同会话续聊正常（本地 `local` profile + mock 模型，Redis 会话存储）。

## 本地镜像包诊断与离线镜像准备（2026-12-31 补验）

用户提供的 `D:\60_数智研发项目\05_需求管理\2026_数智研发_电渠项目\20260521_电渠系统框架升级\20260902_接入灵畿\x86\` 目录内文件实测分类：

- 此前的 `OpenJDK21U-jre_x64_alpine-linux_hotspot_21.0.13.1_2.tar` 等旧 `.tar` 为 **0 字节且 `PermissionError`**，是当时无法导入的直接原因；但 `java21-jre-alpine-21.0.13.1-x86.tar`（173,020,672 B）是完整可导入的 OCI 归档。
- `eclipse-temurin_21-jre-alpine.tar.gz` / `eclipse-temurin_21-jdk-alpine.tar.gz` / `nginx_stable-alpine.tar.gz` / `node_20-alpine.tar.gz` 是 `docker save` 归档（`manifest.json` + `layer.tar`），可直接 `docker load -i`。
- `OpenJDK21U-jre_x64_alpine-linux_hotspot_21.0.13.1_2.tar.gz`（52,334,950 B）是 Adoptium JRE 二进制发行包（`jdk-21.0.13.1+2-jre/bin/java` 为 ELF x86_64），**不是 Docker 镜像包**，不能直接 `docker load`。
- `java21-jre-alpine-21.0.13.1-x86.tar` 是含 `index.json` / `manifest.json` / `oci-layout` 的 OCI 归档，配置 `architecture=amd64`，`RepoTags=java21-jre-alpine:21.0.13.1`，基底 `alpine-minirootfs-3.20.10-x86_64`，内含 Adoptium `jdk-21.0.13.1+2-jre`（`/opt/java/jdk-21.0.13.1+2-jre/bin/java` ELF machine `62=x86_64`）。`docker load -i` 后 `java -version` 输出 `OpenJDK 21.0.13.1 (Temurin-21.0.13.1+2)` 正常；`stat` 为 BusyBox 1.36.1（支持 `-c %s/%n/%F` 等格式，但无 GNU `stat --version`）。此前本地同名的 `java21-jre-alpine:21.0.13.1`（`5aade00bce90`）实际内嵌 aarch64 Java，导入该包后标签已更正到 `8d2124c452eb`。
- 直接向该 Alpine 3.20.10 镜像叠加 Alpine 3.24 的 GNU `stat` 会因 musl 缺少 `renameat2` 失败（`Error relocating /bin/stat: renameat2: symbol not found`）；可行做法是把该包内的 JRE 复制到含 GNU coreutils 9.11 的 Alpine 3.24.4 基底。

离线可用镜像准备（全程零外网）：

1. `docker tag 318550fd7f12 echannel-sandbox-base:3.24-gnu`（本地 Alpine 3.24.4 amd64，含 GNU coreutils 9.11 `stat` 与 `sh`/`tar`/`base64`/`grep`/`find`/`gzip`）
2. `docker load -i "...\java21-jre-alpine-21.0.13.1-x86.tar"`（得到 `java21-jre-alpine:21.0.13.1`，x86_64 OpenJDK 21.0.13.1；BusyBox `stat`）
3. 以 `echannel-sandbox-base:3.24-gnu` 为基底 `COPY --from=java21-jre-alpine:21.0.13.1 /opt/java/jdk-21.0.13.1+2-jre /opt/java/jdk-21.0.13.1+2-jre`，生成 `echannel-sandbox:x86-jre21-gnu`（GNU coreutils 9.11 + 用户指定的 21.0.13.1 JRE）；亦可用 `eclipse-temurin_21-jre-alpine.tar.gz` 生成 `echannel-sandbox:local-jre21-gnu`

`echannel-sandbox:x86-jre21-gnu` 契约自检全通过：`x86_64`、`openjdk 21.0.13.1`、`stat (GNU coreutils) 9.11`、`12`、`/tmp/out/sub/a.txt:1:hello world`、`/tmp/out/sub/a.txt`、`aGVsbG8gd29ybGQK`、`IMAGE_CONTRACT_OK`。以 `AGENT_HARNESS_SANDBOX_IMAGE=java21-jre-alpine:21.0.13.1` 与 `echannel-sandbox:x86-jre21-gnu` 分别启动本地 harness 实例，日志均确认 `filesystem=SandboxBackedFilesystem` 与真实容器启动（`dc292fa4...`、`759d3758...`）、轮末容器自动清理（`agentscope-sandbox` 无残留），`scripts/e2e-smoke.ps1` 输出 `smoke passed`。

### 生产基线 `ubuntu:24.04` 下载与验收（2026-12-31）

`docker.1ms.run` 等既有加速源卡在 layer 下载；改用 `docker pull docker.m.daocloud.io/library/ubuntu:24.04`（40.6s 完成），再 `docker tag docker.m.daocloud.io/library/ubuntu:24.04 ubuntu:24.04`，得到 `sha256:6226d003cc97...`（`linux/amd64`，78.2MB）。

- 镜像契约自检：`x86_64`、`stat (GNU coreutils) 9.4`、`grep (GNU grep) 3.11`、`tar (GNU tar) 1.35`、`base64 (GNU coreutils) 9.4`、`find (GNU findutils) 4.9.0`，`12`、`/tmp/out/sub/a.txt:1:hello world`、`/tmp/out/sub/a.txt`、`aGVsbG8gd29ybGQK`、`IMAGE_CONTRACT_OK`。
- 以默认 `AGENT_HARNESS_SANDBOX_IMAGE=ubuntu:24.04` 启动本地 harness 实例，日志确认 `filesystem=SandboxBackedFilesystem` 与真实容器 `c6d056c46094...` 启动、轮末清理（`agentscope-sandbox` 无残留），`scripts/e2e-smoke.ps1` 输出 `smoke passed`。

至此 design D7 的生产基线镜像契约已在目标镜像上通过；本地离线镜像 `echannel-sandbox:x86-jre21-gnu` / `echannel-sandbox:local-jre21-gnu` 仍可作无外网环境备选。

## 5.1 / 5.3 / 7.1 / 7.3 补验（2026-12-31）

- **5.1 超时与产物隔离**：`AgentScopeDialogueRuntime.effectiveTurnTimeout()` 在 harness + 沙箱开启时把 `agent.harness.sandbox-timeout-seconds` 收敛进单轮有界超时（框架 2.0.5 的 `DockerFilesystemSpec` 无实例级超时 API）；`HarnessSandboxTimeoutTest`（3 项）通过。`HarnessSandboxArtifactIsolationTest`（`AGENT_TEST_DOCKER=1`，`ubuntu:24.04`）在真实容器写入标记文件并断言 GNU `stat`/`grep` 可用、宿主工作区无该产物、`shutdown()` 后无残留容器。
- **5.3 快照生命周期与幂等续跑**：发现并修复生产缺口——`RedisDistributedStore.sandboxSnapshotSpec()` 传给 `RedisSnapshotSpec` 的 TTL 为 `null`，快照不会过期。新增 `HarnessDistributedStoreConfig.harnessSandboxSnapshotSpec` 按 `agent.session.ttl-minutes` 显式设置 TTL，并注入 `DockerFilesystemSpec.snapshotSpec`；`HarnessSnapshotLifecycleIntegrationTest`（`AGENT_TEST_REDIS=1`）验证快照键 TTL、跨副本恢复、清理后不可恢复与执行锁幂等释放。
- **7.1 真实业务三段对话**：本机 RDMP（:8084）+ MySQL（431 条需求）与 newland 真实模型通道下，会话 `newland-3turn-71169e54` 完成「只追问标题、零写入 → 授权创建 `REQ-20261231-0018`（id=487, DRAFT）→ 查回结果」，三轮均 `degraded=false`；`/api/v1/chat/stream` 输出 6 个中文动作事件且无内部工具名泄漏。补验期间发现并修复两项生产缺陷：根 `pom.xml` 由 Boot 4 BOM 引入 `jedis:8.0.2` 导致 fat jar 缺 `JedisPooled`（已在根依赖管理锁定 `7.4.1`）；`AgentScopeModelAdapter` 补 `<seed:tool_call>` 标签解析，避免 newland 真实通道的 XML 工具调用泄漏给用户且无法执行。全仓库 `AGNES_API_KEY= mvn test` 再次 `BUILD SUCCESS`。
- **7.3 双副本灰度与 legacy 回滚**：A（18084, harness + distributed + newland）建会话 3 轮；B（18085, 同配置共享 Redis）读历史 `turnCount=3` 并续聊至 4 轮，含真实 RDMP 查询与结构化解构；B 改为 `AGENT_HARNESS_MODE=legacy` 后读 4 轮历史并召回 `REQ-20261231-0018`，日志确认 0 次 `HarnessAgent` 装配、无沙箱文件系统。全部测试实例已停止，`agentscope-sandbox` 无残留容器。

## 生产上线前运维事项

1. `agentscope-extensions-redis:2.0.5` 的 `RedisDistributedStore` 分布式状态键不带 TTL（快照已按会话 TTL 设置、执行锁自带 TTL），上线前仍需按会话维度补充状态键清理策略。
2. 生产正式灰度按发布窗口执行；本地双副本共享 Redis + 真实 RDMP 数据面的灰度与 `legacy` 回滚演练已通过。

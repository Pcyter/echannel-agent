# echannel-agent 架构说明

> 生成日期：2026-12-12，更新 2026-12-25　|　适用版本：1.0.0-SNAPSHOT（JDK 21 + Spring Boot 4.2.1）
> §1–§8 为迁移前三进程基线；**§9 为拆分形态实现记录**。**现行口径（2026-12-30，变更 `convert-to-modular-monolith` / `monolith v1.0`）**：项目默认以模块化单体运行——`echannel-agent-app` 为聚合组装根，唯一可执行包 `echannel-agent-app/target/echannel-agent.jar` 单进程监听 `8080`；`/api/agent/**`、`/api/rdmp/**`、`/api/graph/**`、`/api/runtime/**` 旧前缀由进程内入口过滤链分发（StripPrefix 等价、限流与路由日志同原网关口径）；模块间调用默认进程内适配（`agent.monolith.inprocess=true`，`false` 时回退 HTTP）；各模块独立启动入口与端口（8081/8082/8084/8085/8080）仅作回退保留。§1–§9 中与上述冲突的端口/多进程/跨进程描述以本提示与 README 为准。事实来源为源码与 `pom.xml`，不依赖 README 的历史描述。
> **路径与章节时效（2026-12-29，变更 `audit-spec-doc-paths`）**：本文件章节结构仍为 2026-12-12 版（未重写），但反引号路径引用已按当时代码普查校正；逐条判定见 `openspec/changes/archive/2026-12-29-audit-spec-doc-paths/path-audit.md`。已下线的实现（如内存审批 `ApprovalService`、网关健康聚合 `HealthProbeService`）保留原条目并就地标注「已下线」，不再作为当前实现描述。

---

## 1. 系统定位

电子渠道 Agent 能力底座：把"模型调用 + 工具调用 + 数据守门 + 会话 + 审批"封装成统一能力，通过 HTTP 对外提供。默认 Mock 模型开箱即跑，生产可切 DashScope / Ollama。

```mermaid
flowchart TB
    Web[Vue 3 控制台<br/>独立构建 :5173] -->|/api/v1| App
    Client[HTTP 客户端] --> App
    subgraph App[echannel-agent-app · 启动与接入]
        TC[ChatController / AdminController]
        CFG[AgentProperties / ModelGatewayConfig]
    end
    subgraph Core[echannel-agent-core · 契约 + 能力实现，仅依赖 common]
        R[契约与运行时<br/>AgentRequest / AgentReply]
        G[守门<br/>Classifier / Masker / Gatekeeper]
        S[会话 / 审批 / 审计]
        M[模型适配<br/>GuardedModelGateway + 五通道]
        T[只读工具<br/>ReadConfigSnapshotTool / SummarizeLogTool]
    end
    subgraph Common[echannel-agent-common · 无业务语义叶子]
        CA[统一信封 ApiResponse / PageResult]
        CT[唯一 TraceContext]
        CL[日志脱敏 LogMasker / MaskingMessageConverter]
        CR[配置资源 config/*.yml + logback]
    end
    App --> Core
    App --> Common
    Core --> Common
    M --> R
```

**依赖铁律**：`common → core → 服务`，三层单向。已核实 pom.xml：`common` 无本项目依赖；`core` 只依赖 `common`；`app`/`graph`/`runtime` 依赖 `{common, core}`；`gateway`/`rdmp` 只依赖 `common`。无反向与循环依赖。三模块 `config`/`tools`/`model` 已退役（2026-12-28，`consolidate-modules-and-unify-dto`），模块数 9→7。

---

## 2. 模块职责

| 模块 | 职责 | 关键包 / 类 |
| --- | --- | --- |
| `echannel-agent-common` | 无业务语义叶子。配置资源（`application-*.yml`、`config/*.yml`、`logback-spring.xml`）、日志脱敏、统一信封与分页、唯一链路上下文、启动报告（`common.startup`，自动配置注册，五个服务共用） | `common.api`、`common.trace`、`common.log`、`common.startup`、`echannel-agent-common/src/main/resources/config/` |
| `echannel-agent-core` | 契约 + 能力实现。工具接口与注册表、运行时端口与 DTO、数据分级/脱敏/守门、会话、审批状态机、审计；并入原 `model`（`core.model`，五通道 + `GuardedModelGateway`）与 `tools`（`core.tool.impl`，2 个只读工具） | `core.tool`、`core.runtime`、`core.guard`、`core.session`、`core.approval`、`core.model` |
| `echannel-agent-app` | 启动与接入。HTTP Controller、配置属性、Redis 会话、`TraceIdFilter` | `app.controller`、`app.dto`、`app.config`、`app.session` |
| `echannel-agent-web` | Vue 3 + Vite + TS 控制台，独立构建，Vite 代理 `/api` 到 `:8080`（单体入口） | `echannel-agent-web/src/` |

> 包边界（B1）：每个服务的类只落在自己的根包下——`runtime` 的对话运行时、rdmp 工具、会话/历史存储、配置属性统一在 `com.nxch.agent.runtime.{config,conversation,dialogue,rdmp,session}`，A2A/AG-UI 端点在 `com.nxch.agent.runtime.{a2a,agui}`；`app` 的类只在 `com.nxch.agent.app.*`。两模块不再共用包名（2026-12-26 由 `remediate-dev-standards-violations` 批量迁移，`git mv` 保留历史）。

---

## 3. 核心链路

### 3.1 单 Agent 对话（P0，已验收）

```
POST /api/v1/chat
  → TraceIdFilter 生成/透传 traceId、taskId、userId → TraceContext(ThreadLocal)
  → ChatController 构造 ToolContext → SessionStore 读写会话
  → AgentRuntime.invoke (DefaultAgentRuntime 单轮占位)
  → GuardedModelGateway.chat：逐消息 inspect → 拒绝即抛 ModelAccessDeniedException
      → Raw 模型调用 → AuditLogger 记 ALLOW/REJECT/ERROR（只记哈希与元数据）
  → AgentReply（text + evidence + confidence + degraded）→ ChatResponse
```

### 3.2 多 Agent 任务包（已下线）

原 `POST /api/v1/tasks/run`（`TaskController` → `TaskRunner` → `SupervisorAgent` → `WorkerAgent` → `TaskEvaluator`）与 core 的 `TaskPackage` 已随 `openspec/changes/remove-p3-task-package` 整体删除。app 未匹配路由由 `GlobalExceptionHandler` 统一返回 HTTP 404 + `code=404`，冒烟第 8 段断言该入口已下线。

### 3.3 工具调用

`AgentTool<T, R>` 接口 → Spring 发现注入 `ToolRegistry`（工具名强制 snake_case、禁止重复）→ `require(name)` 未注册即抛 `ToolNotAllowedException`。`require(name, allowedTools, permissions)` 提供白名单+权限越权校验，但**当前无生产调用方**（仅 AdminController 列举 + 单测），`AgentRequest.allowedTools` 实际未参与校验——这是"默认拒绝"声明与实现之间的一处空转。

---

## 4. 安全设计（实际落地位置）

| 机制 | 实现位置 | 状态 |
| --- | --- | --- |
| 默认拒绝 | `ToolRegistry.java:44-45` 未注册工具抛异常 | 注册层有效；白名单校验层空转 |
| 出网守门 | `GuardedModelGateway.java:30-53`，`ModelGatewayConfig.java:17-20` 装配 `@Primary` | 有效，Raw 通道不暴露为主 Bean |
| L2 拦截 | `DefaultDataClassifier.java` + `DefaultGatekeeper.java` | 有效；L2 命中即拒、不做部分放行 |
| 脱敏 | `DefaultMasker.java`（手机号/证件/银行卡/JWT/AK/内网 IP/邮箱/私钥/Bearer） | 有效；无可逆映射表 |
| 审计 | `Slf4jAuditLogger.java`，只记哈希与元数据 | 仅输出 `AUDIT` logger，未落库 |
| 审批 | 原 `ApprovalService.java`（内存态 `pending→approved/rejected/expired`）已随 `remove-legacy-inmemory-approval` 整段下线；现由 `echannel-agent-graph` 工作流中断 + RDMP 状态机承担 | 无内存态审批表；审批结论落 RDMP，审批人校验在服务端 |
| 链路追踪 | `TraceIdFilter.java` + `TraceContext.java`（ThreadLocal） | 有效；`finally` 中 clear |

**已知硬问题（2026-12-12 review 核实）**

1. **审批身份可伪造**（原内存审批链路已随 `remove-legacy-inmemory-approval` 下线，本条针对该链路的历史结论）：`TraceIdFilter.java:32` 信任客户端 `X-User-Id` 头；`AdminController.java` 审批人取 body `decidedBy`（原标注 99-104 行已越界，该文件现 67 行）。无认证层，任意调用者可伪装审批人。
2. **审批状态竞态**（同上，已随该链路下线消失）：`ApprovalRequest.java:39-49` check-then-set 非原子；`ApprovalService.decide()` 并发可双批准。`ConcurrentHashMap` 只保证 map 操作原子，不保证 value 内状态变更原子。
3. ~~**模型客户端无超时**~~ —— **已修复**（`openspec/changes/remediate-dev-standards-violations`）：原 `DashScopeRawModelGateway.java:34`、`OllamaRawModelGateway.java:31` 为裸 `RestClient.builder().build()`。现四个通道统一经 `ModelHttpClientPolicy` 装配，连接/读取超时由 `agent.model.<channel>.timeout-ms`、`read-timeout-ms` 配置（缺省 3000 / 60000 ms），超时按通道失败上报，不再挂住请求。

---

## 5. 配置与运行

| 项 | 值 | 位置 |
| --- | --- | --- |
| 端口 | 8081 | `application.yml:2` |
| 模型 | 默认 `mock`；可切 `dashscope` / `ollama` | `application.yml:38` |
| 守门 | 默认分级 L1，出网上限 32768 字节 | `application.yml:35-36` |
| 会话 | 默认 memory；生产 profile 切 Redis | `application.yml:47` |
| 审批 | 超时 10 分钟，超时默认拒绝 | `application.yml:50` |
| 虚拟线程 | 启用 | `application.yml:17-18` |
| 审计输出 | `AUDIT` logger，INFO 级 | `application.yml:59` |
| 工具开关 | `allow-demo: true`，演示配置工具默认开 | `application.yml:53` |

构建与验收：

```bash
mvn -q test                       # 已核实 EXIT=0，全绿
mvn -q -DskipTests package
java -jar echannel-agent-app/target/echannel-agent.jar
bash scripts/e2e-smoke.sh          # 8 段：health / summary / tools / ping / 脱敏 / L2 / 审批 / 任务入口下线(404)
```

---

## 6. 扩展点

| 要扩展什么 | 改哪里 | 约束 |
| --- | --- | --- |
| 新模型通道 | 实现 `RawModelGateway`，加 `@ConditionalOnProperty` | 不要绕过 `GuardedModelGateway` 直接注入业务 |
| 新工具 | 实现 `AgentTool<I,R>` 注册为 Spring Bean | 只读起步；权限用 `Permission` 枚举；命名 snake_case |
| 多轮推理 / AgentScope | 替换 `DefaultAgentRuntime` 实现 `AgentRuntime` | 业务只依赖端口，不依赖具体框架 API |
| 会话持久化 | 实现 `SessionStore` | 当前有 memory / Redis 两实现 |

---

## 7. 技术债与边界（按处置优先级）

| 级别 | 项 | 说明 |
| --- | --- | --- |
| P0 | 审批身份伪造、状态竞态 | 见 §4 第 1、2 条；上生产前必须处理（第 3 条"模型客户端无超时"已在 `remediate-dev-standards-violations` 修复） |
| P1 | 工具白名单校验空转 | `require(name, allowedTools, permissions)` 无生产调用方 |
| P1 | 运行时占位 | `DefaultAgentRuntime` 单轮，未接真实 ReAct 循环 |
| P2 | 审计未落库、审批内存态、脱敏无映射表 | README"尚未实现"清单已声明 |
| P2 | 工程治理缺口 | 开发约束见 `.claude/skills/dev-standards/SKILL.md`（条款编号 A/P，唯一正文）；仍无 CONTRIBUTING.md / ADR |

---

## 8. 文档维护约定

- 本文描述**当前实现**，与 README（对外说明 + 未实现清单）互补：README 说"应该是什么"，本文说"实际是什么"。
- 改动涉及模块依赖、安全链路、接口面、配置默认值时，必须同步更新本文对应章节。
- 架构决策（如"为什么并发放 P1"）应另建 `docs/adr/` 记录（建议新建，当前仓库尚无此目录），避免散落在聊天记录里。

---

## 9. 当前实现：模块化单体（默认）/ 独立回退形态 + Graph / A2A / AG-UI

> **现行拓扑（monolith v1.0）**：单进程 `echannel-agent-app`（唯一可执行包，默认 `:8080`）聚合全部模块；`/api/{agent,rdmp,graph,runtime}/**` 由进程内入口过滤链分发，模块间默认进程内调用。下列五节点拓扑为拆分与独立回退形态（保留的模块边界与回退端口）：`gateway :8080`、`app :8081`、`runtime :8082`、`graph :8085`、`rdmp :8084`。与 §1–§8 冲突时以本提示与本节的单体口径为准。

```mermaid
flowchart TB
    Web[Vue 3 控制台 :5173<br/>SSE /chat/stream 或 VITE_AGUI_ENABLED=true] -->|/api 代理到 :8080| MONO
    MONO[echannel-agent-app 单体进程 :8080<br/>进程内入口过滤链：旧前缀分发 / 限流 / 路由日志]
    MONO -->|/api/agent/**| APP[app 能力 :8081<br/>HTTP 接入 / 编排 / 契约适配]
    MONO -->|/api/runtime/**| RT[runtime 能力 :8082<br/>AgentScope 多轮问答 / A2A / AG-UI]
    MONO -->|/api/graph/**| GRAPH[graph 能力 :8085<br/>StateGraph / HITL / A2A]
    MONO -->|/api/rdmp/**| RDMP[rdmp 能力 :8084<br/>需求平台 / MySQL / MCP 工具面]
    APP -.->|进程内 A2A 适配（回退 HTTP）| RT
    GRAPH -.->|进程内只读委托（回退 A2A）| RT
    GRAPH -.->|进程内工具（回退 MCP/REST）| RDMP
    RT -.->|进程内 RdmpClient（回退 REST）| RDMP
    subgraph Shared[共享依赖]
        CORE[echannel-agent-core<br/>守门 / 会话 / A2A / AG-UI 契约 / 模型适配 / 内置工具]
        COMMON[echannel-agent-common<br/>配置资源 / 脱敏 / 信封 / TraceContext]
    end
    RT --> CORE
    APP --> CORE
    GRAPH --> CORE
    CORE --> COMMON
    RDMP --> COMMON
    GW[独立回退 echannel-agent-gateway :8080<br/>原 yml 路由 + 限流] --> COMMON
```

### 9.1 模块与依赖

| 模块 | 端口（单体内：进程内入口 `:8080`；独立回退端口） | 职责 | 依赖 |
| --- | --- | --- | --- |
| `echannel-agent-common` | — | 配置资源、日志脱敏、统一信封与分页、唯一 `TraceContext`、启动报告（`common.startup`，自动配置注册） | 无（本项目内零依赖） |
| `echannel-agent-core` | — | 契约、守门、会话、审批、A2A/AG-UI 协议实现、模型适配（`core.model`）、内置只读工具（`core.tool.impl`） | common |
| `echannel-agent-runtime` | 回退 8082 | 从 app 抽出的 `AgentScopeDialogueRuntime`、rdmp 工具、会话/历史存储、A2A 与 AG-UI 端点（单体路径 `/runtime/**`，经 `/api/runtime/**` 访问） | common + core |
| `echannel-agent-graph` | 回退 8085 | `RequirementApprovalGraph`、`ApprovalWorkflowService`、文件检查点、A2A 端点（单体协议路径 `/graph/**`，经 `/api/graph/**` 访问） | common + core + `spring-ai-alibaba-graph-core:2.1.0.1` |
| `echannel-agent-app` | **单体入口 8080**（回退 8081） | 模块化单体组装根：聚合全部服务模块、统一入口过滤链（`app.monolith`）、`ChatController`、`ChatTurnOrchestrator`、进程内调用适配、A2A 客户端适配 | common + core + runtime + graph + rdmp + gateway |
| `echannel-agent-rdmp` | 回退 8084 | 需求平台 + `spring-ai-starter-mcp-server-webmvc` 受控工具面与需求服务层 | common |
| `echannel-agent-gateway` | 回退 8080 | 独立回退网关：四条前缀路由与令牌桶限流；单体形态由 app 进程内入口过滤链提供等价能力，共享 `gateway` 配置与限流/路由日志口径 | common |

依赖方向：`common → core → 服务`。`runtime`/`graph` 依赖 `{common, core}`，`gateway`/`rdmp` 只依赖 `common`（不依赖 `core`——为减少模块数而反向依赖判违反）；`app` 是唯一聚合根，依赖全部服务模块；跨服务进程内调用经调用方模块端口接口与 `app.monolith` 适配解耦。`AgentApplication` 扫描全局包并排除 `RuntimeApplication`、`GraphApplication`、`RdmpApplication`、`GatewayApplication`，同时 `@MapperScan("com.nxch.agent.rdmp.mapper")` 扫描需求平台 Mapper。`graph`/`rdmp`/`gateway`/`runtime` 可执行包均加 `<classifier>exec</classifier>`（主 artifact 为普通 jar 供聚合依赖，独立启动包为 `*-exec.jar`）。

#### 9.1.1 对话能力与工具目录（`improve-dialogue-graph-approval-flow` 后口径）

对话运行时（`AgentScopeDialogueRuntime`）面向用户的业务能力固定为四件套，全部经 RDMP REST 工具面落地；能力清单由 `CapabilityCatalog` 从 `ToolRegistry` 生成，systemPrompt 不再拼原始工具名：

| 工具名（内部） | 用户能力 | 权限 | 意见/必填 |
| --- | --- | --- | --- |
| `rdmp_requirement_query` | 查询需求（状态/优先级/类型/关键词，分页） | 只读，默认放行 | 无 |
| `rdmp_requirement_create` | 新增需求 | 写，需前端勾选授权 | title 必填 |
| `rdmp_requirement_approve` | 审批通过（REVIEWING→SCHEDULED） | 写，需单独授权 | 无（remark 可选） |
| `rdmp_requirement_reject` | 驳回（REVIEWING→REJECTED） | 写，**独立授权项**，与审批互不替代 | **remark 必填**（驳回原因） |

行为要点（均为本轮变更落地的回归口径）：

- **审批/驳回编排**：resolve → precheck → execute → report（`RequirementReviewFlow`）。编码 `REQ-YYYYMMDD-NNNN` 与裸数字 id 都可定位；解析不到唯一目标时给出核对/候选文案，不机械追问「需求编号」；同一字段第二次追问必须换策略（给可复制的格式示例）。
- **预检查询不得当结论**：审批/驳回轮里的只读定位查询不作为最终答复；查询轮按查询结果正常收口（0 条如实报 0 条，不编造）。
- **纠正话术**（「上一步已经提交过了」等）触发只读核对，据实说明当前状态，不重复写、不重复追问。
- **版本冲突**（上游 1005）：只读刷新后请用户确认是否按最新版本继续，不自动重试写入。
- **降级续跑**：模型通道失败轮记录 `PendingTurn`，用户回复「继续/重试/再来一次」等续跑词时重放原输入；无待续操作时直接说明；中断前可能已写入的（`mayHaveWritten`）先只读核对再决定是否重放写操作。
- **槽位来源**：只有用户原话抽取值（user）与实体解析结果（resolved）落槽；模型自造参数无原话依据不落槽；`page/size/version` 等内部参数经白名单拦截，不进入「已记下的信息」。

### 9.2 Graph 工作流与 MCP

- `StateGraph` 两条链路共用一张图：新建链路 `submit → analyze → approval_opinion → [interruptBefore("persist")] → persist`；既有需求评审链路（`ApprovalWorkflowService.submit` 带 `ReviewTarget` 时）`submit(EXISTING) → review_precheck → approval_opinion → [interruptBefore("review_persist")] → review_persist`。`interruptBefore` 为覆盖式赋值，两个中断节点必须一次 varargs 传入。共享 `OverAllState` 键含 `REVIEW_MODE/TARGET_*`（`ReplaceStrategy`）。
- 驳回决策空意见直接返回可读失败且不 `updateState`，流程停留中断点；`persist` 的 REJECT 分支写意见与 `STATUS_REJECTED`，需求不落库；既有评审经 `transitionExisting` 流转（REJECT 必填意见）。
- HITL 中断态判据为检查点快照 `StateSnapshot.next()` 指向非 `__END__`/`__START__` 的待执行节点（`getPendingInterruption` 对编译期 `interruptBefore` 返回空）；恢复走 `updateState` + `invoke(Map.of(), updated.withResume())`，批准/修改/驳回三路径幂等，驳回不落库。
- 检查点：`FileSystemSaver`（`graph.checkpoint.type=file`，默认 `./data/graph-checkpoints`），可选 `MemorySaver`；`workflowId` 即 checkpoint `threadId` 与落库幂等键。
- **编排式分析委托**：`analyze` 与 `review_precheck` 两个分析节点在 `NodeToolPermissions` 校验通过后（两节点均授予 `a2a_requirement_analysis`），经 `RequirementAnalysisDelegator` / `A2aRequirementAnalysisDelegator` 按 runtime AgentCard 的 `requirement_analysis` 技能发起只读委托（`X-Allowed-Tools` 为空，`workflowId` 派生确定性 `taskId = a2a-analyze-<workflowId>`）。**单体默认经进程内 `A2aClient`（`InProcessRuntimeA2aClient`）复用运行时 A2A 端点逻辑，不依赖 8082 端口；`agent.monolith.inprocess=false` 或独立 graph 启动时走 HTTP JSON-RPC A2A。** 委托前先按 `taskId` 调一次 `GetTask`：对端已完成则直接复用产物，不重复发起分析（runtime 侧任务状态落 `agent.a2a.task-store-dir`，默认 `./data/a2a-tasks`，重启后仍可命中）；已失败则允许重新委托，其余非终态转 `GetTask` 轮询。
- **产物与降级**：runtime 要求模型按「摘要 / 风险点 / 建议」三行小标题输出，`RequirementAnalysisParser` 解析成 `status`/`summary`/`risks`/`suggestions`/`taskId`（结构不可识别时只给摘要，不猜风险与建议）；Graph 侧写入 `ANALYSIS`（委托结论 + 本地历史需求补充）、`ANALYSIS_SUMMARY`、`DELEGATED_TASK_ID`，`approvalOpinion` 基于中文摘要生成。不可达/版本不匹配/超时/产物非法均进入可读 `FAILED` 并保留检查点与任务标识，不生成审批意见、不写 RDMP；写工具被守门拒绝时被调侧返回 A2A `auth-required` 态与 `AUTHORIZATION_REQUIRED` 结论，调用方提示「需要写操作授权」，与「信息不足」（`input-required`）分开报。`agent.a2a.delegate-enabled=false` 回退 `LocalRequirementWorkflowTools` 本地只读查询；`agent.a2a.runtime-url` 默认 `http://localhost:8082`，`agent.a2a.delegate-timeout-ms` 默认 `15000`。
- rdmp MCP 工具面：`rdmp_requirement_search`（只读）、`rdmp_requirement_write_opinion`（写）、`rdmp_requirement_persist`（写，事务+幂等）。`McpToolAuthorization` 校验 `X-User-Id`/`X-Trace-Id` 必填与写工具 `X-Allowed-Tools` 显式授权；Graph 侧 `NodeToolPermissions` 最小化绑定，双侧默认拒绝。
- REST：`POST /api/v1/workflows/requirements`、`GET /api/v1/workflows/requirements/{workflowId}`、`POST /api/v1/workflows/requirements/{workflowId}/decision`（单体经统一入口加 `/api/graph` 前缀，独立回退经网关加前缀）。
- **既有需求评审的对外入口**：同一条 REST 提交接口以 `mode=existing` + `requirementId`/`reqCode` 进入评审链路（`ReviewTarget`），标题与描述可空；未声明 `mode` 时保持新建语义、标题与描述必填（缺失返回 400，`mode=existing` 但缺目标标识同样 400）。A2A 侧在 `SendMessage` 的 `submit` 分支接受同名 `mode`/`requirementId`/`reqCode` 参数，缺目标返回 `-32602`，任务 `metadata` 回带 `reviewMode`/`targetRequirementId`/`targetReqCode`，便于调用方核对命中的是哪条既有需求。
- **当前边界与数据面切换**：`agent.workflow-tools.mode` 显式三选一——`local`（`LocalRequirementWorkflowTools` 进程内桩，只跑流程、不写业务库）、`rdmp`（`RdmpRequirementWorkflowTools` 走需求平台受控 REST：按编号/标识预检、按版本+操作人流转、创建需求并写审批意见）与 `inprocess`（`InProcessRequirementWorkflowTools`，单体进程内直连需求平台服务层，不经 HTTP；单体默认）。实现均用显式 `@ConditionalOnProperty`/`@ConditionalOnExpression` 声明，不依赖 `@ConditionalOnMissingBean`；单体默认 `inprocess` 与 `agent.monolith.inprocess=true` 配套，`inprocess=false` 时回退 HTTP 实现。RDMP 的业务错误（如 1008「仅审批人可执行」）以响应体 `code/message` 上报，Graph 只把中文业务原因透给用户，内部细节统一降级为「请稍后重试」。注意：RDMP 侧无 `workflowId` 唯一键，新建需求的重复保护仍由图侧检查点与幂等键承担；新建需求在 RDMP 是 `DRAFT`，图内审批通过后按 `agent.workflow-tools.after-persist`（默认 `submit-review`）追加一次 `submit_review` 交回平台评审队列（`DRAFT→REVIEWING`），交回失败时如实上报「需求已创建 <reqCode>，但未能进入评审」。
- **审批人（reviewer）随创建写入**：REST `SubmitRequest.reviewer` 与 A2A `params.reviewer` → 状态 `reviewer` → `PersistCommand.reviewer` → 创建请求体 `reviewer`；空值不发该字段。平台 `reviewerOnly` 判定为「reviewer 非空则必须 reviewer==operator，为空则 !operator.equals(reporter)」，因此若不显式指定审批人，提交人自己创建的评审在自己名下无法批准（1008「仅审批人可执行」）。历史数据同样适用：`REQ-20261227-0073` 已补 `submit_review` 到 `REVIEWING`，但其 reviewer 为空，仍需他人审批。
- **新建必须登记审批人**：新建模式提交在进入状态图之前校验 `reviewer`，为空直接返回 `NEEDS_INPUT`（`missingFields=["需求审批人"]`）且**不创建检查点**；`reviewer` 已显式纳入 `keyStrategyFactory`，随快照持久化。REST 侧同一规则以 400「新建需求必须指定审批人」前置拦截；`mode=existing` 不登记审批人。对话链路的新建工具在未指定审批人时默认取当前操作人，避免对话创建后无人可批。
- **决策身份校验**：`POST .../decision` 与 A2A `action=decide` 都必须携带 `X-User-Id`；服务端与快照登记的审批人比对，缺失、不一致或流程未登记审批人时返回可读 `failure` 并保持中断态，**不恢复流程、零写入**。既有需求评审只校验身份存在（审批人由数据面流转规则判定），不重复比对。
- **控制台写入口**：需求页新建与详情抽屉的通过/驳回在 `VITE_WORKFLOW_WRITE_PATH=on` 时改走工作流（两段式：提交到中断点 → 中断卡确认 → 落库/流转），关闭时保持直连 `/api/rdmp`。抽屉提交携带当前版本，预检发现需求已被他人修改时拒绝流转并提示复核。
- **工具模式必须与用途匹配**：`local` 是演示/单测用的进程内桩，只把新建需求落在内存；它的既有需求预检**直接拒绝**（`WorkflowToolUnavailableException`，提示切 `mode=rdmp`），不再返回写死的「评审中 + 版本 1」——否则版本乐观锁会把携带最新版本的正常提交误判成「已被他人修改」。启动时 `WorkflowToolsModeReporter` 打印实际生效模式：`rdmp` 打 INFO 并带数据面地址，非 rdmp 打 WARN 说明「新建只落内存、既有评审会被拒绝」。

### 9.3 A2A 1.0 / AG-UI 协议

- A2A 零第三方依赖实现位于 `echannel-agent-core`：`A2aProtocol`（AgentCard / A2aTask / JSON-RPC 2.0，固定 `protocolVersion="1.0"`，含 `RequirementAnalysis` 结构化产物契约）、`A2aClient`、`HttpJsonRpcA2aClient`。runtime 与 graph 均发布 AgentCard 与 JSON-RPC 端点（模块内 `/runtime` 与 `/graph` 前缀，对外经 `/api/runtime/**` 与 `/api/graph/**` 可达；独立回退服务仍为 `GET /.well-known/agent-card.json` 与 `POST /a2a`），AgentCard 仅声明已实现的 `JSONRPC` 绑定，单体地址按 `agent.monolith.public-base-url` 生成；app 侧 `A2aAgentRuntime` 与 graph 侧 `A2aRequirementAnalysisDelegator` 都经 `A2aClient` 端口协作——单体默认 `InProcessRuntimeA2aClient`（进程内复用运行时端点任务逻辑），`agent.monolith.inprocess=false` 时 `HttpJsonRpcA2aClient`。委托透传身份/追踪/授权头，被调侧重新校验写授权；app 不直接调用 graph。
- AG-UI：`AguiRuntimeEndpoint` + `AguiEventMapper` 在模块内 `POST /runtime/agui`（单体对外 `/api/runtime/agui`）输出 `RUN_*`/`REASONING_MESSAGE_*`/`TOOL_CALL_*`/`TEXT_MESSAGE_*`/`CUSTOM`/`RUN_FINISHED`，只推用户可见中文摘要；`RUN_FINISHED.outcome.interrupts[]` 呈现待确认写操作，同 `threadId` 带 `resume[]` 恢复，`REJECT` 直接终止不调用运行时。
- 前端：`echannel-agent-web/src/api/agui.ts` 解析帧，`ChatPanel.vue` 以 `VITE_AGUI_ENABLED` 切换，默认保留原 SSE `/chat/stream`。

### 9.4 模式开关与验证

- `agent.runtime.mode=embedded|a2a`（默认 `embedded`）：`a2a` 时 app 侧内嵌 `AgentScopeDialogueRuntime` 与四个 rdmp 工具（query/create/approve/reject）退场，`A2aAgentRuntime` 生效；单体默认经进程内 `A2aClient` 适配，`scripts/demo-up.ps1 -Embedded` 为兼容提示（单体已内置运行时）。
- `agent.monolith.inprocess`（默认 `true`）：单体进程内调用开关（RDMP 客户端、工作流工具、A2A 客户端）；置 `false` 回退 HTTP 客户端（需独立服务在运行），入口过滤链与旧前缀分发保持不变。
- 入口过滤链（`MonolithEntryFilter`）：`/api/agent|rdmp|graph|runtime/**` 前缀重写、Trace/User 头透传、三前缀共桶限流（`/api/rdmp/**` 与 `/actuator/health` 豁免）、`gateway.route`（`inprocess://<route>`）与 `gateway.route.miss` / 限流日志；对应 `openspec/specs/monolith-runtime`。
- 启动脚本：`scripts/demo-up.ps1`/`demo-up.sh` 默认单进程（`echannel-agent-app/target/echannel-agent.jar`，8080），覆盖端口占用检查、健康等待、`-Stop`/`--no-build` 清理、`-WithWeb -Agui`/`--web` 前端切换；独立启动回退时的可执行包为 `echannel-agent-{gateway,rdmp,graph,runtime}-exec.jar`。
- 验证口径：`mvn clean test` 全绿；单体 `local` 启动仅 8080 后端监听，`/actuator/health` 200，四类旧前缀与 `/api/runtime/.well-known/agent-card.json`、`/api/graph/.well-known/agent-card.json` 200（AgentCard 声明单体前缀地址），`/api/runtime/agui` SSE 帧序列完整，超限返回 429，`-Stop` 退出。

### 9.5 流程视图（只读查看）

把「流程长什么样、这条需求卡在哪一步」从读代码变成看页面，不引入 Spring AI Alibaba Studio（该构件仅发布到 1.0.0.2，2.1.x 线无对应版本，与当前 Spring Boot 4.2.1 + Spring AI 2.1.1 不兼容）。

- 后端只读端点（`echannel-agent-graph`，包 `com.nxch.agent.graph.controller`）：
  - `GET /api/v1/workflows/debug/diagram?type=mermaid|plantuml` → `data: {type, content}`，内容由 `CompiledGraph.getGraph(GraphRepresentation.Type, title)` 生成；`GraphRepresentation.Type` 仅支持 `MERMAID` / `PLANTUML` 两种文本，不出 PNG。
  - `GET /api/v1/workflows/debug/trace/{workflowId}` → `data: [{node, next, state}]`，来自 `getStateHistory`，**按时间顺序**返回（框架原生为新→旧，`GraphViewQuery` 内已反转），未知实例返回空数组。
- 只读约束：`GraphViewQuery` 只调用 `getGraph` / `getStateHistory`，不碰 `invoke` / `updateState` / `withResume`，查看在实现层无法推进流程；回归测试 `GraphViewQueryTest.traceDoesNotAdvanceWorkflow` 固定该约束。
- 响应口径：统一信封 `{code, message, data, traceId}`（`controller/ApiResponse`），失败码 `1011`（结构图）/`1012`（轨迹），失败信息为可读中文且不含异常类名；`traceId` 优先取 `X-Trace-Id` 透传值。
- 前端：`echannel-agent-web/src/views/GraphWorkflowView.vue` 左图右轨迹，点某步看状态快照；Mermaid 以动态 `import()` 懒加载（独立分包，约 300KB），加载失败退化为可复制的原始文本，轨迹查询不受影响；支持 `?view=graph&workflowId=xxx` 深链与「复制链接」。
- 顶栏约定修订：由「品牌 + 一个文字按钮」改为「品牌 + 至多两个文字按钮」，需求/字典/流程视图三态切换，任一时刻只显示另外两个入口（`App.vue`）。
- 已知现象：一次「中断后恢复」会产生两条相邻且节点相同的检查点（中断时一条、恢复时一条），轨迹按事实全量呈现，未做去重；如需区分可后续在 UI 标注「中断点恢复」。

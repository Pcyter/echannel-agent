# echannel-agent

电子渠道 Agent 能力底座（P0）。JDK 21 + Spring Boot 4.2.1，Maven 多模块 + Vue 3 前端。

需求与变更记录见 `openspec/`：`openspec/specs/` 是当前能力基线，`openspec/changes/` 是在途变更（提案 / 规格增量 / 设计 / 任务）。产品化说明与历史方案见 `docs/`。

## 版本说明

以下按版本汇总已交付能力；接口、命令与配置细节以对应章节为准。

### graph-v1.0

`graph-v1.0` 交付面向需求审批的 Graph 工作流能力：

- **Graph 工作流服务**：`echannel-agent-graph`（:8085）以 Spring AI Alibaba Graph Core `StateGraph` 承载确定性需求审批流程。新建链路为 `submit → analyze → approval_opinion → [人工中断（HITL）] → persist`，既有需求评审链路为 `submit(mode=existing) → review_precheck → approval_opinion → [人工中断（HITL）] → review_persist`；落库前通过 `interruptBefore` 暂停并等待人工决策，文件检查点以 `workflowId` 作为 threadId 与幂等键，服务重启后可恢复，重复提交返回既有结果。流程双入口：REST 与 A2A 1.0（`SendMessage` / `GetTask`，AgentCard 发布于 `/.well-known/agent-card.json`）。
- **需求提交**：新建提交校验标题与描述，缺失时返回待补充字段清单且不推进流程；必须显式指定审批人（`reviewer`），审批人随流程快照持久化。既有需求评审以 `mode=existing` 提交，预检需求当前状态与版本；需求不在评审中或已被他人修改时拒绝流转，不另建需求记录。
- **审批与驳回**：中断点支持 `APPROVE` / `MODIFY` / `REJECT` 三种决策。批准按审批意见落库（既有评审执行通过流转）；修改后批准使用修改后的意见落库或流转；驳回必须填写意见，流程进入已驳回终态且不写入需求记录。决策须携带调用方身份（`X-User-Id`）并与快照登记的审批人一致，缺失或不一致时拒绝且零写入。
- **节点对接 AgentScope 实现 ReAct 分析**：`analyze` 与 `review_precheck` 节点经 A2A 1.0 按对端 AgentCard 的 `requirement_analysis` 技能委托独立问答运行时（:8082）；运行时以 AgentScope `ReActAgent` 承载多轮「理解—决策—执行—复核」循环，只做只读分析并返回结构化分析结论（`status` / `summary` / `risks` / `suggestions` / `taskId`），写入流程状态供 `approval_opinion` 节点生成待人工确认的审批意见。委托请求不携带写授权，按确定性任务标识先 `GetTask` 复用已完成或在跑任务；运行时对委托任务登记 `working` 后立即返回，分析在后台执行，调用方轮询 `GetTask` 取回终态，同一任务并发不会重复发起分析；对端不可达、超时或产物不合规时进入可读失败态并保留任务标识与检查点，超时提示「需求分析超时，任务已保留，可重试取回」，与不可达、不可用分开呈现；`agent.a2a.delegate-enabled=false` 可回退本地只读查询。
- **辅助完成节点任务**：审批意见与落库等节点通过受控 MCP 工具面访问需求平台数据（`rdmp_requirement_search` 只读查询、`rdmp_requirement_write_opinion` 写审批意见、`rdmp_requirement_persist` 事务幂等落库；既有评审使用 `rdmp_requirement_precheck_existing`、`rdmp_requirement_transition`），`NodeToolPermissions` 按节点最小化绑定工具，与需求平台侧 `McpToolAuthorization` 形成双侧默认拒绝。控制台可只读查看流程结构图与执行轨迹（含分析摘要），新建需求与既有评审经工作流中断确认后写入（`VITE_WORKFLOW_WRITE_PATH=on`）。
- **本版本不包含**：审计落库、脱敏可逆映射表、审批落库与消息通知（见[尚未实现（按 P0 清单）](#尚未实现按-p0-清单)）。

接口、命令与配置细节见[需求审批 Graph 工作流（:8085）](#需求审批-graph-工作流8085)与 [A2A / AG-UI 协议分工](#a2a--ag-ui-协议分工)；相关变更记录见 `openspec/changes/archive/` 下的 `2026-12-27-graph-orchestrates-agentscope`、`2026-12-27-wire-console-to-requirement-workflow`。

### agentscope + graph v1.1

`agentscope + graph v1.1` 把 AgentScope 对话底座与 Graph 需求审批合并成一个版本视图，汇总当前整体交付：

- **AgentScope 对话底座**：`AgentScopeDialogueRuntime`（`@Primary`）以 AgentScope `ReActAgent` 承载多轮「理解—决策—执行—复核」，模型经 `AgentScopeModelAdapter` 回到 `GuardedModelGateway` 统一守门；4 个需求工具经 `AuthorizingAgentTool` 默认拒绝 + 本轮白名单放行，写操作唯一出口为 `RdmpClient`；`agent.runtime.mode=embedded|a2a` 决定运行时归属（默认 `embedded` 进程内，`a2a` 转发 :8082）。五个模型通道只作为 `RawModelGateway` 装配，出网一律经守门。
- **思考过程与响应结构**：`POST /api/v1/chat/stream` 推送 `thinking`（`UNDERSTAND`/`PLAN`/`ACT`/`OBSERVE`/`ANSWER` + 耗时）、`result`、`error` 三类帧，过程最多 5 条用户可理解的动作摘要，不返回原始思维链、系统提示词、内部工具标识或敏感入参原文；响应增可选 `status`/`steps`/`clarification`，旧字段语义不变。仅在零 `thinking` 帧的连接失败时回退同步 `/chat`。
- **对话历史与控制台**：历史按 `X-User-Id` 隔离，保留 7 天、每用户 50 会话、每会话 50 轮、列表摘要 60 字，Redis 不可用时降级为空列表；每次进入 AI 助手新建会话；新增「运维台」只读视图，把运行摘要与工具清单变成可核对的页面事实，接口不可达时如实降级。需求查询结果经大模型分解为子任务 / 验收标准 / 风险 / 影响范围并以 Markdown 渲染，模型不可靠时退回原始查询结果。
- **需求工具与数据面**：对话侧 4 个需求工具（新建 / 查询 / 审批 / 驳回），写工具默认拒绝、被拒返回中文「需要授权」；未指定审批人时默认取当前操作人。RDMP 需求管理（:8084）自有 MySQL，项目管理能力已下线，`t_req_project` 为可空历史遗留表。
- **Graph 需求审批**：能力见 [graph-v1.0](#graph-v10)，本版本未改动其流程、HITL 中断与检查点口径。
- **互联、治理与可观测**：服务间 A2A 1.0（AgentCard / `SendMessage` / `GetTask`，`SendMessage` 登记后即返回 `working`、调用方轮询取终态，建连 / 单次请求 / 轮询总预算三段超时分离）；前端 AG-UI 事件流为可选通道（`VITE_AGUI_ENABLED=true`）。五个服务统一输出 `service.started` 启动报告（实际端口 + `costMs`，可用 `--agent.startup.report.enabled=false` 关闭）；关键业务节点留痕 + `%mask` 脱敏 + `traceId` 贯穿 MDC、响应头与模型出站；网关令牌桶只拦 `/api/agent/**`（容量 10、补充 5/s），超限 429 / `code=4290`；前端请求默认超时；`dev-standards` 按 A（阿里基线）/ P（本项目铁律）/ B（技术选型边界）三支编号，带版本号与变更日志。后端模块由 9 个归并为 7 个（config 并入 common，model/tools 并入 core，交互类型归位 `dto`），内存态人工审批链路已下线。
- **本版本不包含**：审计落库、脱敏可逆映射表、审批落库与消息通知（见[尚未实现（按 P0 清单）](#尚未实现按-p0-清单)）；两项在途变更未计入本版本——`convert-to-monolith`（单模块单进程、统一 `/api/v1/**`）与 `adopt-harness-agent`（HarnessAgent 工作区 / Plan Mode / 子 Agent / 沙箱 / 分布式状态）。

接口、命令与配置细节见[接口](#接口)、[思考过程展示（SSE）](#思考过程展示sse)、[关键配置](#关键配置)与[需求审批 Graph 工作流（:8085）](#需求审批-graph-工作流8085)；变更记录见 `openspec/changes/archive/` 下的 `2026-12-28-unify-startup-report`、`2026-12-29-add-ops-console-view`、`2026-12-29-requirement-llm-decomposition`、`2026-12-29-new-session-per-assistant-entry`、`2026-12-29-remove-legacy-inmemory-approval`。

### agentscope + harness v1.3

`agentscope + harness v1.3` 在 AgentScope 对话底座、Graph 需求审批与既有五服务拓扑之上，将问答运行时升级为 `HarnessAgent`：

- **HarnessAgent 工程化运行时**：`AgentScopeDialogueRuntime` 经 `HarnessAgentFactory` 装配 `HarnessAgent`，默认 `agent.harness.mode=harness`，启用工作区工具、Plan Mode、任务列表、子 Agent（内置 `general-purpose` 与只读 `requirement-reviewer`）、上下文压缩、大工具结果卸载及 Docker 沙箱；`agent.harness.mode=legacy` 可回退裸 `ReActAgent`，既有会话槽位与历史继续可读。工作区默认 `./.agentscope/workspace`，可由 `AGENTSCOPE_WORKSPACE` 覆盖，只读种子（`AGENTS.md`、`tools.json`、`knowledge/`、`subagents/requirement-reviewer.md`）启动时物化。
- **授权、守门与写入边界**：工作区、Plan Mode、子 Agent 与沙箱触发的模型调用仍统一经 `AgentScopeModelAdapter` → `GuardedModelGateway`；`AuthorizingAgentTool` 与 `HarnessPermissionPolicy` 对业务写工具默认拒绝，拒绝规则向子 Agent 继承，不启用跳过权限评估的模式，退出 Plan Mode 也不自动放行写操作；业务写入唯一出口仍是 `RdmpClient`，Graph 侧写入仍经受控 MCP 工具面。沙箱不可用或关闭时宿主侧 `execute` / `write_file` / `edit_file` 一律拒绝，不回退宿主 shell；沙箱产物不回传业务库。
- **五服务与协议边界**：后端仍由 `echannel-agent-gateway`（:8080）、`echannel-agent-app`（:8081）、`echannel-agent-runtime`（:8082）、`echannel-agent-rdmp`（:8084）、`echannel-agent-graph`（:8085）组成，前端 `echannel-agent-web`（:5173）独立构建。对话在 app 内嵌运行时（`agent.runtime.mode=embedded`，默认）或经 A2A 转发 `:8082`（`a2a`；一键五进程脚本默认以该模式启动 app）；Graph 的新建/既有评审链、HITL、文件检查点与只读分析委托口径不变。服务间保留 A2A 1.0（AgentCard / `SendMessage` / `GetTask`），前端默认 SSE `/api/v1/chat/stream`，`VITE_AGUI_ENABLED=true` 可切 AG-UI。
- **会话、历史与可选分布式**：会话存储支持 `memory` / `redis`，对话历史默认保留 7 天、每用户 50 会话、每会话 50 轮；Harness 状态与既有 `(userId, sessionId)` 复合键同源，默认使用会话存储对应的 `AgentStateStore`。`agent.harness.distributed-enabled=false` 时单副本运行；多副本需显式启用 Redis 分布式状态、沙箱快照与 `SET NX PX` 执行锁，并按运维策略清理状态键（框架 2.0.5 的分布式状态键不带 TTL）。沙箱默认镜像 `ubuntu:24.04`、隔离粒度 `SESSION`，须满足 POSIX / GNU 工具链契约，禁用 `alpine` / distroless。
- **本版本不包含**：审计落库、脱敏可逆映射表、审批落库与消息通知（见[尚未实现（按 P0 清单）](#尚未实现按-p0-清单)）；不把 Vue 前端产物打入后端 jar；`monolith` 与 `pyagent` 是同一远端的独立实现分支，不属于 `main` 的部署形态（见[Git 分支与实现变体](#git-分支与实现变体)）。

接口、命令与配置细节见[Harness 对话底座与运维配置](#harness-对话底座与运维配置)、[模块结构](#模块结构)、[对话流式调用链（:8081 → 运行时）](#对话流式调用链8081--运行时)、[需求审批 Graph 工作流（:8085）](#需求审批-graph-工作流8085)与 [A2A / AG-UI 协议分工](#a2a--ag-ui-协议分工)；变更记录见 `openspec/changes/archive/` 下的 `2026-12-31-adopt-harness-agent` 及 `harness-agent-runtime` 主规格。

## 系统架构总览（agentscope + harness v1.3）

> 适用范围：当前 `main` 分支的 JDK 21 + Spring Boot 4.2.1 多模块实现。`monolith`、`pyagent` 的拓扑、端口和启动方式不同，见下一节，不套用本图。

```mermaid
flowchart TB
    WEB["echannel-agent-web :5173<br/>Vue 3 控制台"] --> GW["echannel-agent-gateway :8080<br/>统一出口 / 路由 / 前缀剥离"]
    GW -->|"/api/agent/** → 8081"| APP["echannel-agent-app :8081<br/>HTTP 接入 / 对话编排"]
    GW -->|"/api/runtime/** → 8082"| RT["echannel-agent-runtime :8082<br/>HarnessAgent / 会话 / A2A / AG-UI"]
    GW -->|"/api/graph/** → 8085"| GRAPH["echannel-agent-graph :8085<br/>StateGraph / HITL / 检查点"]
    GW -->|"/api/rdmp/** → 8084"| RDMP["echannel-agent-rdmp :8084<br/>RDMP 需求平台 / 受控工具面"]
    APP -->|"默认 embedded 进程内；a2a 模式 A2A 1.0"| RT
    GRAPH -->|"A2A 1.0 只读分析委托"| RT
    GRAPH -->|"MCP 受控工具"| RDMP
    RT -->|"REST"| RDMP
    RT -.->|"工作区 / 沙箱"| DOCKER["Docker 沙箱<br/>默认 ubuntu:24.04"]
    RT -.->|"会话 / 历史 / 可选分布式状态"| REDIS[("Redis")]
    RDMP --> MYSQL[("MySQL rdmpdb")]
```

| 层次 | 组成 | 主要职责 |
| --- | --- | --- |
| 渠道层 | `echannel-agent-web`（Vue 3 + Vite + TS，:5173） | 工作台（默认首页：需求与运行看板）、需求、字典、流程视图、运维台与对话抽屉；默认 SSE `/api/v1/chat/stream`，`VITE_AGUI_ENABLED=true` 切 AG-UI；需求写入口由 `VITE_WORKFLOW_WRITE_PATH` 切换到 Graph 工作流 |
| 网关层 | `echannel-agent-gateway`（:8080） | 统一入口、yml 路由与限流，`/api/{agent,runtime,graph,rdmp}/**` 统一 `StripPrefix=2` 转发 |
| 接入编排层 | `echannel-agent-app`（:8081） | HTTP 接入、对话编排（`ChatTurnOrchestrator`）、DTO 与配置装配；`agent.runtime.mode=embedded\|a2a` 决定内嵌运行时或经 A2A 转发 `:8082` |
| 智能运行时层 | `echannel-agent-runtime`（:8082） | 默认 `HarnessAgent`（`legacy` 回退 `ReActAgent`）、AgentScope 模型适配与守门、4 个需求工具、思考过程 SSE、会话与历史、A2A 服务端、AG-UI 事件流 |
| 工作流层 | `echannel-agent-graph`（:8085） | Spring AI Alibaba Graph `StateGraph` 需求审批、HITL 中断恢复、文件检查点、A2A 1.0 服务端、只读流程视图；分析节点单向委托 runtime |
| 需求数据层 | `echannel-agent-rdmp`（:8084） | 需求 / 评论 / 历史 / 统计 / 字典与受控 MCP 工具面，自有 MySQL `rdmpdb` |
| 共享底座 | `echannel-agent-common`、`echannel-agent-core` | 配置资源、日志脱敏、统一信封、`TraceContext`、启动报告；契约、工具注册表、数据分级与守门、模型适配、会话、A2A / AG-UI 协议基础 |
| 外部依赖 | MySQL、Redis、Docker、模型通道 | 业务数据；会话 / 历史 / 可选分布式状态；沙箱隔离执行；Mock / DashScope / Ollama / agnes / newland 模型通道统一经守门出网 |

### 三条关键链路

1. **对话链路**：`Web → Gateway → app :8081 → ChatTurnOrchestrator → AgentScopeDialogueRuntime → HarnessAgent（或 legacy ReActAgent）→ AuthorizingAgentTool → RdmpClient → RDMP :8084`。默认 `agent.runtime.mode=embedded` 在 app 进程内执行；切换 `a2a`（或使用一键五进程脚本的默认参数）后由 app 经 A2A 转发 `:8082`，工具日志相应只出现在 runtime 进程。流式帧、回退口径与工具授权见[对话流式调用链（:8081 → 运行时）](#对话流式调用链8081--运行时)、[运行归属与前端分支](#运行归属与前端分支)与[写操作口径](#写操作口径)。
2. **Graph 审批与只读委托链路**：`Web / Gateway → graph :8085 → StateGraph`，新建与既有评审在落库前经 `interruptBefore` 人工中断，文件检查点以 `workflowId` 为幂等键；`analyze` / `review_precheck` 节点经 A2A 1.0 单向委托 runtime 做只读分析，落库经 RDMP 受控 MCP 工具面。Graph 不进入 app 的对话链路，app 也不直接调用 Graph；详见[需求审批 Graph 工作流（:8085）](#需求审批-graph-工作流8085)与 [A2A / AG-UI 协议分工](#a2a--ag-ui-协议分工)。
3. **数据与安全治理链路**：RDMP 自有 MySQL；runtime 的会话/历史使用内存或 Redis（生产切 Redis），Harness 分布式状态为可选增强；模型出网唯一经 `GuardedModelGateway`，日志 `%mask` 脱敏与 `traceId` 贯穿请求、MDC 和模型出站；业务写操作保持授权默认拒绝与唯一出口。落地位置见[安全设计落地位置](#安全设计落地位置)与[关键配置](#关键配置)。

### Harness 运行边界

- `agent.harness.mode=harness` 默认启用；`legacy` 仅作紧急回滚，退回裸 `ReActAgent`，不删除既有会话历史。
- 工作区与计划文件按 `(userId, sessionId)` 隔离，不同用户复用同一 `sessionId` 不共享工作区、计划状态或沙箱快照；工作区种子随启动物化，`tools.json` 每次按 classpath 刷新且不允许配置白名单。
- 沙箱默认开启（`agent.harness.sandbox-enabled=true`），不可达或关闭时本轮以可读降级返回，不回退宿主 shell；沙箱文件与命令产物不自动回传业务库。
- 压缩阈值、大工具结果卸载、沙箱镜像与分布式开关的默认值和全部环境变量见[Harness 对话底座与运维配置](#harness-对话底座与运维配置)；灰度时先在单副本验证，再按需启用多副本分布式底座。

## Git 分支与实现变体

以下为截至 2026-12-31 对同一远端仓库各分支的核对结果。分支会继续演进，阅读、构建或运行前请先执行 `git branch --show-current`，并以该分支的 README、构建文件和配置为准；若本地分支引用过期，可先执行 `git fetch origin` 再查看。

| 分支 | 定位 | 技术栈 / 构建 | 进程与入口 | 适用场景 / 注意 |
| --- | --- | --- | --- | --- |
| `main` | 当前主线，即本 README 与 `agentscope + harness v1.3` 架构说明的目标分支 | Java 21 + Spring Boot 4.2.1；Maven 7 模块（`common`、`core`、`app`、`rdmp`、`gateway`、`graph`、`runtime`）；AgentScope `2.0.5` + `agentscope-harness`；Vue 3 前端独立构建 | gateway `:8080` + app `:8081` + runtime `:8082` + rdmp `:8084` + graph `:8085`；web `:5173` | 完整五服务开发、Harness 运行时与 Graph 审批；启动与验收见本 README |
| `graph-v1.0` | Graph 需求审批工作流的版本分支，保留 `graph-v1.0` 阶段的代码与说明 | Java / Spring Boot 多模块；具体模块与依赖版本以该分支 `pom.xml` 为准 | 以该分支 README、配置与启动脚本为准 | 查看或复现早期 Graph 工作流版本；日常开发与发布以 `main` 为准 |
| `monolith` | Java **模块化单体**分支：保留 Maven 模块，但收敛为单进程单可执行包 | Java 21 + Spring Boot 4.2.1；6 个 Maven 子模块（`common`、`core`、`app`、`rdmp`、`graph`、`runtime`），由 `app` 聚合启动；前端独立构建 | 单进程默认 `:8080`，入口脚本为 `scripts/demo-up.*`；前端 `:5173` | 单机部署或简化演示；进程内协作、兼容旧前缀；不是删除全部 Maven 模块的单模块工程 |
| `pyagent` | Python 实现分支：Python 主工程，已移除 Java / Maven 主实现 | Python >= 3.12；FastAPI + LangChain / LangGraph + SQLAlchemy + PyMySQL；`uv` / `pyproject.toml` 构建 | 单进程双端口：`9080` 网关入口 + `9081` 内部直连；Vue 前端独立构建 | Python 实现、评测与对比；前端联调需将代理指向 `9080` 或设置 `VITE_GATEWAY_URL` |

### `monolith`：模块化单体

`monolith` 分支把原五进程收敛为单进程，但**不删除模块目录**：根 `pom.xml` 仍是 `packaging=pom`，保留 6 个 Maven 子模块，由 `echannel-agent-app` 聚合启动，唯一可执行包为 `echannel-agent-app/target/echannel-agent.jar`，默认监听 `8080`。旧入口前缀 `/api/agent/**`、`/api/rdmp/**`、`/api/graph/**`、`/api/runtime/**` 仍由单进程接收，并在进程内完成等价 `StripPrefix=2` 分发；app、graph、runtime、rdmp 的协作改为进程内调用，`agent.runtime.mode=embedded`、`agent.workflow-tools.mode=inprocess`。A2A / AgentCard / AG-UI 端点收敛到 `/api/runtime/**` 与 `/api/graph/**`，无前缀直连入口不再单独注册。

该分支 README 另载有 `slim v1.1`：进一步移除独立 `echannel-agent-gateway` 模块、独立启动类与 `*-exec.jar`，并移除进程内 / HTTP 回退链路，模块间调用固定为进程内实现。具体配置键、部署脚本和注意事项以该分支 README 为准。

### `pyagent`：Python 实现

`pyagent` 分支是 Python 主工程，已通过 `remove-java-artifacts` 移除 Java/Spring 多模块实现，`pyagent/` 为唯一后端源码：`gateway/`（前缀路由、CORS、令牌桶限流）、`runtime/`（ReAct 对话运行时、模型网关、守门、SSE）、`rdmp/`（SQLAlchemy 模型与需求平台）、`graph/`（LangGraph 审批工作流、HITL、检查点）、`interop/`（A2A 1.0 / AG-UI）与 `session/`（会话与历史）。单进程同时监听 `9080`（网关入口）与 `9081`（内部直连，不走网关限流），可用 `PYAGENT_PORT_GATEWAY` / `PYAGENT_PORT_INTERNAL` 覆盖；启动与数据库初始化使用该分支 `scripts/run-pyagent.*` 和 `scripts/init_rdmp_db.py`。

该分支保留独立的 Vue 3 + Vite 前端；前端默认代理仍指向旧 Java 网关 `8080`，联调时需把代理目标改为 `9080` 或设置 `VITE_GATEWAY_URL`。具体启动参数、评测入口和前端适配范围以该分支 README 为准。

### 多工作区提示

当前机器上的 `E:\workspace\echannel-agent`、`E:\workspace\echannel-agent-monolith`、`E:\workspace\echannel-agent-py` 是同一远端仓库的不同检出目录，不是当前工作树内的子目录。前两者核对时为 `main` 与 `monolith` 分支，后者为 `pyagent` 分支；查看代码、构建或提交前先在各目录执行 `git branch --show-current`，不要把一个目录的端口、命令、模块结构或构建产物套用到另一个目录。各分支定位不承诺功能实时同步或相互兼容。

## 模块结构

| 模块 | 职责 | 依赖 |
| --- | --- | --- |
| `echannel-agent-common` | 公共底座：配置资源（`application-*.yml`、`config/*.yml`、logback）、日志脱敏、统一信封与分页、唯一 `TraceContext` | 无（本项目内零依赖） |
| `echannel-agent-core` | 契约与能力实现：工具契约与注册表、运行时端口、数据分级/脱敏/守门、会话；模型适配（`core.model`，Mock / DashScope / Ollama / agnes / newland 统一走出网守门）与内置只读工具（`core.tool.impl`）已并入本模块 | common |
| `echannel-agent-app` | 启动模块：HTTP 接入、交互 DTO（`app.dto`）、配置装配、A2A 调用适配（:8081）；`agent.runtime.mode=embedded\|a2a` 切换运行时归属 | common + core + runtime |
| `echannel-agent-runtime` | 独立 AgentScope 问答服务（:8082）：多轮思考、工具执行、会话/历史存储、守门、A2A 1.0 与 AG-UI 事件流；可执行包为 `echannel-agent-runtime.jar` | common + core |
| `echannel-agent-graph` | 需求审批工作流服务（:8085）：四节点 `StateGraph`、HITL 中断恢复、文件检查点、A2A 1.0 服务端；交互类型在 `graph.dto` | common + core + graph-core |
| `echannel-agent-rdmp` | 需求平台管理（RDMP）：需求/评论/历史/统计/字典与受控 MCP 工具面，自有 MySQL（:8084）；交互类型在 `rdmp.dto`，实体转视图在 `service.ViewMapper`；项目管理能力已下线（`t_req_project` 为历史遗留表） | common（不依赖 core/app） |
| `echannel-agent-gateway` | 后端网关：统一出口、yml 路由、前缀剥离、Agent/Graph/Runtime 路由限流（:8080） | common |
| `echannel-agent-web` | 前端控制台（Vue 3 + Vite + TS，:5173），默认 SSE `/chat/stream`，`VITE_AGUI_ENABLED=true` 切 AG-UI；需求的写入口由 `VITE_WORKFLOW_WRITE_PATH=on` 切到 Graph 工作流 | 独立构建 |

依赖方向：`common -> core -> 服务`；`app`/`graph`/`runtime` 依赖 `{common, core}`，`gateway`/`rdmp` 只依赖 `common`；`app -> graph` 走 A2A。禁反向与循环依赖，也不为减少模块数让 `gateway`/`rdmp` 依赖 `core`。

## Docker 全量部署（MySQL + Redis + 五后端 + Nginx 前端）

```powershell
Copy-Item .env.docker.example .env.docker   # 首次：修改密码/模型密钥
powershell -ExecutionPolicy Bypass -File scripts/docker-up.ps1
```

默认访问前端 <http://localhost:8088>、网关 <http://localhost:8080/actuator/health>；MySQL/Redis 宿主端口分别为 **13306/16379**，不会与本机已有的 3306/6379 冲突。MySQL 空数据卷首启自动执行 `scripts/mysql/` 初始化脚本。停止用 `scripts/docker-down.ps1`（保留数据卷），`-Volumes` 才会删除数据库等全部卷。

完整说明见 [Docker 全量部署与运维手册](docs/docker-deployment.md)，包括仅启动后端、复用外部 MySQL/Redis、Maven 私服构建、SSE 反代、沙箱 override、上线巡检、MySQL/运行卷备份恢复、升级回滚、日志清理与故障应急处置。

## 内网演示（推荐入口）

目标：单机内网演示「需求平台 + Agent 控制台 + 统一网关」，不接外部模型服务。

### 1. 建库（仅首次）

```bash
mysql -h127.0.0.1 -uroot -p < scripts/mysql/01_schema.sql
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/02_dict_init.sql
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/03_dict_item_version.sql          # 幂等
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/04_requirement_project_id_nullable.sql  # 幂等，旧库补迁移
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/05_user_auth.sql                         # 幂等，旧库补用户/会话表
```

脚本序列固定为 `01 → 02 → 03 → 04 → 05`：01 建表（`project_id` 已为可空，并含 `t_sys_user` / `t_sys_login_session`）、02 初始化三类需求字典、03 补字典项版本列、04 对旧库把 `project_id` 改可空并清理 `PROJECT_STATUS` 字典（幂等，新库执行只输出跳过提示）、05 对旧库补用户/会话表并幂等插入 6 个内置账号占位行（密码哈希由 RDMP 启动时回填）。

默认库名 `rdmpdb`、账号 `root`；联调环境用 `RDMP_DB_URL` / `RDMP_DB_USER` / `RDMP_DB_PASSWORD` 覆盖（`echannel-agent-rdmp/src/main/resources/application.yml:10-14`）。

### 2. 一键启动五进程（+ 可选前端）

```powershell
# Windows（推荐）
powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1                    # gateway 8080 + app 8081 + runtime 8082 + rdmp 8084 + graph 8085
powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -WithWeb -Agui     # 另起前端 5173，切到 AG-UI 事件流
powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -Embedded          # 回滚：仅三进程（gateway/app/rdmp），app 内嵌运行时 + 同步 /chat
powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -SkipBuild         # 复用已打包 jar
powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -Stop

# Linux / macOS / Git Bash
bash scripts/demo-up.sh up local --web
bash scripts/demo-up.sh down
```

电脑没有 MySQL 时，rdmp 进程仍能启动，但接口会报错；`-WithWeb` 前需先在 `echannel-agent-web` 执行 `npm install`。

### 3. 访问与演示顺序

| 入口 | 地址 |
| --- | --- |
| 前端控制台 | http://localhost:5173 （需先登录；工作台默认首页 / 需求 / 字典 / 流程 / 运维台 / 用户管理（仅 ADMIN）；深链 `?view=home\|requirements\|dicts\|graph\|status\|users`，未登录登录后回到原深链；对话在右下浮动抽屉） |
| 网关健康 | http://localhost:8080/actuator/health |
| Agent 接入健康 | http://localhost:8081/actuator/health |
| 问答运行时健康 / AgentCard | http://localhost:8082/actuator/health · http://localhost:8082/.well-known/agent-card.json |
| 需求平台健康 | http://localhost:8084/actuator/health |
| 工作流健康 / AgentCard | http://localhost:8085/actuator/health · http://localhost:8085/.well-known/agent-card.json |

网关路由：`/api/agent/** → 8081`、`/api/runtime/** → 8082`、`/api/graph/** → 8085`、`/api/rdmp/** → 8084`，统一 `StripPrefix=2`；三个 Agent 前缀均计入令牌桶限流。

建议演示路径：对话（Mock 回答 + 脱敏/L2 拦截）→ 状态（运行摘要/工具）→ 需求（新建 → 提交评审 → 审批通过 → 启动开发 → 验收 → 关闭）→ 字典（改文案不发版）。

审批通过只在需求平台内完成状态流转（REVIEWING→SCHEDULED），不向其他服务发起任何调用。

### 4. 演示环境边界（务必知悉）

- **已启用登录鉴权**：RDMP 业务接口仅接受 `Authorization: Bearer <token>` 或受信内部凭证 `X-Internal-Token`，浏览器侧 `X-User-Id` 不再作为身份；`reviewer` 审批人校验（错误码 1008）仍是防误操作的软约束。
- **仅限内网**：网关与 rdmp 的 CORS 全放行，禁止公网暴露；上线前务必覆盖默认密码与内部 Token。
- **数据可重置**：演示库为独立 `rdmpdb`，需要重来时可 DROP 后重跑 01/02/03/04/05。
- **不接真模型时**：`local` profile 用 Mock 模型 + 内存会话，零外部依赖；要真模型改 `-Profile newland`（需 `NEWLAND_AUTH_TOKEN`）。

### 5. RDMP 登录与用户管理

内置 6 个账号：`admin`（`ADMIN`）与 `user01`～`user05`（`USER`），初始密码均为 `123456`，首次登录强制改密（密码须 8–64 位且同时包含字母与数字）。用户管理接口 `/api/v1/users` 仅 `ADMIN` 可访问，停用或重置密码会立即撤销目标用户的全部会话。

| 环境变量 | 作用 | 适用服务 |
| --- | --- | --- |
| `RDMP_ADMIN_INITIAL_PASSWORD` | 覆盖 `admin` 初始密码（缺省 `123456`），仅为空密码哈希占位行回填，不覆盖已修改密码 | `echannel-agent-rdmp` |
| `RDMP_INTERNAL_TOKEN` | 内部服务凭证：RDMP 校验，Runtime 调用 RDMP 时携带 `X-Internal-Token`。留空会在三处启动时输出告警；Docker Compose 对未设置/空值使用仅限本地演示的默认值 `dev-internal-token-local-only`，生产必须显式替换 | `echannel-agent-rdmp`、`echannel-agent-runtime` |
| `WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN` | Graph 侧 RDMP 内部凭证，必须与 `RDMP_INTERNAL_TOKEN` 的值完全一致；生产必须显式替换演示默认值 | `echannel-agent-graph` |

Docker 部署时在 `.env.docker` 中设置上述变量（见 `.env.docker.example`）；本地 `scripts/run-local.sh` 在未设置 `RDMP_INTERNAL_TOKEN` 时会使用同一演示默认值并打印告警。三个服务都必须在启动日志中确认“内部服务凭证已配置”，且不出现“内部服务凭证未配置”告警。

启动/重启顺序：先重启 `rdmp`，再重启 `runtime` 与 `graph`，使三者读取同一内部凭证。

**Agent 对话提示“暂时查不到需求/未登录或登录态已失效”的排查**：

1. 浏览器能正常看需求列表，但对话里查询/创建/审批失败，通常是 Agent 服务到 RDMP 的内部凭证问题，不是网页登录态失效；**仅重新登录网页不能修复服务间凭证**。
2. 查看 `rdmp`、`runtime`、`graph` 启动日志：出现“内部服务凭证未配置”告警时，在 `.env.docker`（或本地 `.env.local`）中为 `RDMP_INTERNAL_TOKEN` 与 `WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN` 设置相同且足够长的随机值，按顺序重启三个服务。
3. 运行 `bash scripts/smoke-rdmp.sh`（需设置 `RDMP_INTERNAL_TOKEN`，支持 `RDMP_BASE_URL` 覆盖）验证：无凭证返回 `1013`、错误凭证被拒绝、有效内部凭证可只读查询需求。
4. 错误码含义：`1013` Agent 服务未获授权（凭证缺失/不一致，或会话失效）；`1015` 相关身份需先完成初始密码修改；`1016` 已认证身份无对应操作权限。前两类应联系管理员核对配置/身份，不要把 `1013` 当成“需求不存在”。

快速验证（网关前缀 `/api/rdmp/` 或直连 RDMP `:8084`）：

```bash
# 未登录应返回 401 / code=1013
curl -s http://localhost:8080/api/rdmp/api/v1/users

# 登录并保存 Token（首次登录须调用 /change-password 改密后才能访问业务接口）
TOKEN=$(curl -s -X POST http://localhost:8080/api/rdmp/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"123456"}' | node -pe "JSON.parse(require('fs').readFileSync(0,'utf8')).data.token")

curl -s -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/rdmp/api/v1/auth/me
curl -s -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/rdmp/api/v1/users
```

## 启动

先打包（app 各通道共用同一个 jar；rdmp 与 gateway 各自独立打包）：

```bash
mvn -q -DskipTests package
```

### 启动完成标识（五个服务一致）

`gateway`、`app`、`runtime`、`rdmp`、`graph` 启动成功后都输出同一个方框与一行固定字段（由 `common` 的自动配置统一提供，各服务无需配置）：

```text
+------------------------------------------------------------+
|  echannel-agent-runtime 启动成功 (Started in 8.9s)         |
|  Profile : newland                                         |
|  Port    : 18082                                           |
+------------------------------------------------------------+
service.started name=echannel-agent-runtime port=18082 profiles=newland costMs=8948
```

- `port` 是进程**实际监听**端口：`--server.port` 覆盖、随机端口都按真实值输出，不取 `application.yml` 的配置值；
- `costMs` 是到应用就绪（`ApplicationReadyEvent`）的耗时，**不等于接口可用时间**；
- 多进程排查时 `grep service.started` 一行即可分辨谁起来了、占哪个端口；某个服务需要纯 Boot 原始输出时，用 `--agent.startup.report.enabled=false` 关闭（缺省开启）。

### 后端各模型通道

每个通道一个 Spring profile（`application-<profile>.yml`），用 `--spring.profiles.active=<profile>` 切换；密钥一律走环境变量，不写入配置文件。**`application.yml` 默认 `active: newland`，即无参启动即内部模型。**

| profile | 通道 | 端点 / 模型 | 需要的环境变量 |
| --- | --- | --- | --- |
| **`newland`（默认）** | 内部模型 | `` / `newland-coding` | `NEWLAND_AUTH_TOKEN` |
| `agnes` | agnes | `https://api.agnes-ai.cn/v1` / `agnes-3.0-flash` | `AGNES_API_KEY` |
| `local` | Mock（离线、零外部依赖） | 本地模拟（无独立 yml，走 `application.yml` 的 `provider=mock`） | 无 |
| `prod` | DashScope + Redis 会话 | 阿里云 / `qwen-plus` | `DASHSCOPE_API_KEY`（+ Redis 连接） |
| —（无独立文件） | Ollama | 本地 `http://localhost:11434` / `qwen2.5:7b` | 无，`--agent.model.provider=ollama` 启动 |

```bash
# 1. 内部模型 newland（默认 profile；NEWLAND_AUTH_TOKEN 已配置用户环境变量，新开终端自动继承）
java -jar echannel-agent-app/target/echannel-agent.jar

# 2. agnes（AGNES_API_KEY 已在用户环境变量中）
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=agnes

# 3. Mock 模型（离线开发 / 跑冒烟脚本，不依赖任何外部服务）
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=local

# 4. 生产（DashScope + Redis）
export DASHSCOPE_API_KEY=sk-xxx
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=prod
```

可选覆盖（均有默认值，一般不用设）：

- newland：`NEWLAND_BASE_URL` / `NEWLAND_MODEL` / `NEWLAND_TIMEOUT_MS`（默认 3000000ms）
- agnes：`AGNES_BASE_URL` / `AGNES_MODEL`
- ollama：`OLLAMA_BASE_URL`

输出上限（对话回答长度）：`agent.model.max-tokens` 默认 1024，`newland` profile 在 `application-newland.yml` 里设为 **4096**——该通道模型必先输出思维链，1024 会被思维链吃光、正文为空（历史故障见 `openspec/changes/model-truncation-empty-reply`）。截断时通道会用 `agent.model.newland.retry-max-tokens`（默认 8192）自动重试一次，但首次调用耗时超过 `agent.model.newland.retry-budget-ms`（默认 90000）就不再重试，直接给「回答被截断」提示。

单轮超时：`agent.dialogue.timeout-seconds`（默认 180，收敛到 30~600）。该通道单次答复实测 21~71 秒，整轮写死 90 秒会把正常回答判成「模型服务不可用」。以上配置改后都需重启进程。

多通道并行演示时用 `--server.port` 区分端口，例如：

```bash
java -jar echannel-agent-app/target/echannel-agent.jar                                                          # newland（默认）-> 8081
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=agnes   --server.port=8082  # agnes   -> 8082
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=local   --server.port=8083  # mock    -> 8083
```

所有通道只作为 `RawModelGateway` 装配，出网内容统一经 `GuardedModelGateway` 逐条守门（L2 拦截、脱敏、体积上限、审计无旁路）。

### 前端

```bash
cd echannel-agent-web
npm install
npm run dev
```

访问 `http://localhost:5173`，Vite 会把 `/api` 代理到后端网关 `http://localhost:8080`（网关再按前缀转发到 8081 / 8084）；要对接其他网关实例，改 `vite.config.ts` 的代理目标即可。

## 关键配置

`echannel-agent-app/src/main/resources/application.yml`：

| 配置项 | 默认 | 说明 |
| --- | --- | --- |
| `agent.model.provider` | `mock` | `mock` / `dashscope` / `ollama` / `agnes` / `newland` |
| `agent.guard.default-class` | `L1` | 默认数据分级；调成 `L2` 即全拦截 |
| `agent.guard.max-payload-bytes` | `32768` | 单次出网体积上限 |
| `agent.session.store` | `memory` | `memory` / `redis` |
| `agent.conversation.retention-days` | `7` | 历史对话保留天数（按会话最后活跃时间） |
| `agent.conversation.max-sessions` | `50` | 每用户最多保留的会话数，超出淘汰最久未活跃的 |
| `agent.conversation.max-turns` | `50` | 每会话最多保留的轮次数 |
| `agent.conversation.snippet-length` | `60` | 历史列表末条摘要的字符数 |
| `agent.dialogue.interjection-enabled` | `true` | 是否允许运行中插话合并进活动轮（关闭后退化为停止并重发） |
| `agent.dialogue.interjection-queue-capacity` | `8` | 单个活动轮排队插话上限，超出返回可读拒绝 |
| `agent.profile-memory.enabled` / `AGENT_PROFILE_MEMORY_ENABLED` | `true` | 用户级长期记忆总开关；关闭后不读、不写、不注入，面板显示关闭状态 |
| `agent.profile-memory.store` / `AGENT_PROFILE_MEMORY_STORE` | `memory` | `memory`（本地/测试，重启丢失）或 `redis`；`prod` profile 显式使用 `redis` |
| `agent.profile-memory.key-prefix` / `AGENT_PROFILE_MEMORY_KEY_PREFIX` | `nxch:agent:user-profile:` | 独立 Redis 前缀，实际 key 追加 userId 的 SHA-256，不复用会话或 Harness state key |
| `agent.profile-memory.ttl-days` / `AGENT_PROFILE_MEMORY_TTL_DAYS` | `365` | 画像独立 TTL（天），仅成功写入/更新时续期，只读不续期 |
| `agent.profile-memory.max-facts` / `AGENT_PROFILE_MEMORY_MAX_FACTS` | `20` | 单用户最多画像条目数 |
| `agent.profile-memory.max-value-chars` / `AGENT_PROFILE_MEMORY_MAX_VALUE_CHARS` | `200` | 单条值最大字符数，超限拒绝整条而非静默截断 |
| `agent.profile-memory.max-injected-chars` / `AGENT_PROFILE_MEMORY_MAX_INJECTED_CHARS` | `1200` | 系统提示中画像段总字符上限，优先保留最近更新的事实 |
| `agent.profile-memory.max-tech-stack-items` / `AGENT_PROFILE_MEMORY_MAX_TECH_STACK_ITEMS` | `10` | 技术栈条目最大项数 |
| `agent.profile-memory.auto-capture` | `false` | 首期固定关闭，只保存用户本轮明确表达的指令，不自动抽取工具结果或模型推断 |

生产 profile：`--spring.profiles.active=prod`，切换到 DashScope + Redis。各模型通道的完整启动命令见上文[「启动 → 后端各模型通道」](#后端各模型通道)。

### Harness 对话底座与运维配置

`agent.harness.mode=harness`（默认）用 `HarnessAgent` 全量启用工作区工具、Plan Mode、子 Agent（`general-purpose` + `requirement-reviewer`）、压缩/大结果卸载与 Docker 沙箱；所有模型调用仍经 `AgentScopeModelAdapter` → `GuardedModelGateway`，业务写唯一出口仍是 `RdmpClient`，`HarnessPermissionPolicy` 按本轮 `allowedTools` 默认拒绝写工具。主要配置项见 `echannel-agent-runtime/src/main/resources/application.yml`：

| 配置项 / 环境变量 | 默认 | 说明 |
| --- | --- | --- |
| `agent.harness.mode` / `AGENT_HARNESS_MODE` | `harness` | `harness` 全量启用；`legacy` 紧急回滚到既有裸 `ReActAgent` 装配，旧会话槽位与历史可读 |
| `agent.harness.workspace` / `AGENTSCOPE_WORKSPACE` | `./.agentscope/workspace` | 工作区根；按 `(userId, sessionId)` 编码生成会话子目录，计划文件与工作区互不串用 |
| `agent.harness.plan-mode-enabled` / `task-list-enabled` | `true` | 开启计划模式与任务列表，不开 `allowShellInPlanMode`；`plan_exit` 只切模式，不放权写工具 |
| `agent.harness.compaction-trigger-messages` / `compaction-keep-messages` | `20` / `10` | 上下文压缩阈值与保留条数；超过阈值的历史摘要收敛，不硬丢槽位 |
| `agent.harness.tool-result-eviction-chars` | `80000` | 大工具结果卸载阈值，仅保留预览与恢复指引 |
| `agent.harness.sandbox-enabled` / `AGENT_HARNESS_SANDBOX_ENABLED` | `true` | 关闭时宿主侧 `execute` / `write_file` / `edit_file` 一律拒绝，不回退宿主 shell |
| `agent.harness.sandbox-image` / `AGENT_HARNESS_SANDBOX_IMAGE` | `ubuntu:24.04` | 沙箱基线镜像契约：POSIX 工具链（`sh`、`tar`、`base64`、GNU `stat`、`grep -rHnF`、`find`），禁用 `alpine` / distroless；不配置 `artifactDeliveryTarget`，沙箱产物不回传业务库 |
| `agent.harness.sandbox-isolation-scope` | `SESSION` | 沙箱隔离粒度，不得放宽到跨会话共享 |
| `agent.harness.distributed-enabled` / `AGENT_HARNESS_DISTRIBUTED_ENABLED` | `false` | 多副本时开启分布式底座，见下文 |

工作区只读种子位于 `echannel-agent-runtime/src/main/resources/agentscope/workspace/`（`AGENTS.md`、`tools.json`、`knowledge/README.md`、`subagents/requirement-reviewer.md`），启动时物化到会话工作区：`AGENTS.md` 等用户文件已存在时不覆盖，`tools.json` 每次按 classpath 原文刷新且禁止设置 `allow` 白名单。装配与权限策略见 `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/HarnessAgentFactory.java` 与 `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/HarnessPermissionPolicy.java`。

**离线镜像准备（本地验收）**：`java21-jre-alpine-21.0.13.1-x86.tar`（OCI 归档）与 `eclipse-temurin_21-jre-alpine.tar.gz`（`docker save` 归档）可直接 `docker load -i`，但基底是 Alpine 3.20.10，仅带 BusyBox `stat`；`OpenJDK21U-jre_x64_alpine-linux_hotspot_21.0.13.1_2.tar.gz` 是 JRE 二进制发行包，不能直接 `docker load`。无外网时可将导入镜像内的 JRE 复制到含 GNU coreutils 9.11 的本地基底，生成满足 POSIX/GNU `stat` 契约的镜像，并通过 `AGENT_HARNESS_SANDBOX_IMAGE` 指向它；生产仍以 `ubuntu:24.04` 为基线（默认加速源卡在 layer 下载时可改拉 `docker.m.daocloud.io/library/ubuntu:24.04` 再标记），详见 `openspec/changes/adopt-harness-agent/verification-matrix.md`。

**多副本三件套**：`AGENT_HARNESS_DISTRIBUTED_ENABLED=true` 时，`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/config/HarnessDistributedStoreConfig.java` 用与 `spring.data.redis` 相同的连接参数创建 `RedisDistributedStore`，一次提供分布式 `AgentStateStore`、沙箱快照与 `SET NX PX` 执行锁，与会话存储的 `nxch:agent:session:` 分前缀（默认 `nxch:agent:state:session:` / `store:` / `snapshot:` / `guard:`）。因 `agentscope-extensions-redis` 按 Jedis 7.4.1 编译而 Spring Boot 4 BOM 管理 Jedis 8（已移除 `JedisPooled`），根 `pom.xml` 依赖管理统一锁定 `jedis:7.4.1`（`echannel-agent-runtime/pom.xml` 同步声明）仅服务 harness 底座，会话存储仍走 Lettuce。注意框架 2.0.5 的分布式状态键不带 TTL，启用多副本前须由运维补充按会话清理策略；沙箱快照通过 `harnessSandboxSnapshotSpec` 按 `agent.session.ttl-minutes` 显式设置 TTL，执行锁自带 TTL；沙箱不可用或镜像自检未通过时返回中文降级说明与追踪号，不回退宿主 shell。

**灰度与回滚**：先在单副本灰度，再切多副本；异常时设置 `AGENT_HARNESS_MODE=legacy`（或 `agent.harness.mode=legacy`）重启，回到裸 `ReActAgent`，既有 `SessionStore` 槽位与历史仍可读。设计约束见 `openspec/changes/adopt-harness-agent/design.md`。

## 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/chat` | 同步对话 |
| POST | `/api/v1/chat/stream` | 流式对话（SSE），实时推送「思考过程」与最终结果 |
| POST | `/api/v1/chat/turns/interject` | 运行中插话（请求体 `{sessionId,taskId,input}`），合并进当前活动轮上下文 |
| POST | `/api/v1/chat/turns/cancel` | 停止活动轮（请求体 `{sessionId,taskId,reason?}`），服务端推送 `cancelled` 终态但不回滚已执行写操作 |
| GET | `/api/v1/profile/memory` | 当前用户长期记忆快照 `{enabled, anonymous, facts, updatedAt}` |
| DELETE | `/api/v1/profile/memory/{field}` | 删除当前用户指定字段并返回最新快照；字段限 `occupation/role/display_name/team/tech_stack/work_context` |
| DELETE | `/api/v1/profile/memory?all=true` | 显式确认后清空当前用户全部画像并返回空快照；缺少有效字段或 `all=true` 时拒绝 |
| GET | `/api/v1/admin/health/summary` | 运行摘要 |
| GET | `/api/v1/admin/tools` | 工具清单与权限 |
| POST | `/api/v1/skills/uploads` | 上传个人技能包（multipart `file`，可选 `overwrite`；同名 409 携带现有摘要） |
| GET | `/api/v1/skills` | 个人技能生效视图列表（个人 + 全局，同名个人覆盖） |
| GET | `/api/v1/skills/{name}?source=` | 技能详情（`personal`/`global`/`effective`，不返回服务器绝对路径） |
| POST | `/api/v1/skills/{name}/fork` | fork 全局技能为个人副本 |
| POST | `/api/v1/skills/{name}/enabled` | 启停个人技能（`{"enabled":true|false}`） |
| DELETE | `/api/v1/skills/{name}?confirm=true` | 删除个人技能（移入回收站） |
| POST/GET/DELETE | `/api/v1/admin/skills/**` | 全局技能管理员维护（同构五端点；Bearer+ADMIN 或 `X-Internal-Token` 维护通道） |
| GET | `/actuator/health` | 健康检查 |

请求头可选：`X-Trace-Id`、`X-Task-Id`、`X-User-Id`。缺省时自动生成。显式传入 `X-Task-Id` 时，以 `(X-User-Id, sessionId, X-Task-Id)` 复用已完成轮次的结果，避免重试或流式中断造成重复写入。

### 思考过程展示（SSE）

前端对话默认走 `POST /api/v1/chat/stream`（`text/event-stream`），发送后立即展开「思考过程」折叠区，逐条追加阶段摘要与耗时；收到 `result` 帧后自动收起过程、展示最终正文，用户仍可点击「思考过程」手动展开回看，历史会话默认收起。加载文案随最新阶段更新。

| 事件帧 | 数据 | 说明 |
| --- | --- | --- |
| `thinking` | `{"seq":1,"phase":"UNDERSTAND","summary":"正在理解你的需求","elapsedMs":0}` | 阶段进展；`phase` 为 `UNDERSTAND` / `PLAN` / `ACT` / `OBSERVE` / `ANSWER` |
| `result` | 与 `POST /api/v1/chat` 的 `data` 同构（`ChatResponse`） | 最终回答、`status`、`steps` 等 |
| `interjection-accepted` | `{"seq":1,"input":"只看评审中的需求","state":"QUEUED"}` | 运行中插话已被接收，等待下一安全检查点并入 |
| `interjection-applied` | `{"seq":1,"state":"APPLIED","checkpoint":"MODEL_CALL_BOUNDARY"}` | 插话已在安全检查点合并进模型上下文 |
| `cancelled` | `{"reason":"USER_STOPPED","traceId":"...","writeOccurred":false,"steps":[],"partialText":"..."}` | 用户停止或客户端断连后的唯一终态；保留已到达正文，不再推送 `result` |
| `error` | `{"message":"...","traceId":"..."}` | 可读错误文案与追踪号 |

响应头带 `Cache-Control: no-cache`、`X-Accel-Buffering: no`，每 15 秒发送心跳注释帧，超时为 `agent.dialogue.timeout-seconds + 30s`；网关 `/api/agent/**` 原样透传流。

展示边界：仅推送用户可理解的阶段动作摘要（与 `AgentReply.steps()` 同源、最多 5 条），不返回原始思维链、系统提示词、内部工具标识或敏感入参原文。`POST /api/v1/chat` 同步契约不变。

一轮流式对话只以 `result` / `error` / `cancelled` 之一收口。控制台在生成期间提供四个独立操作：「停止」终止当前轮并清空追加队列；「停止并重发」停止当前轮后以输入框内容新开一轮；「插话」调用 `POST /chat/turns/interject` 把内容并入当前运行上下文（气泡展示待并入/已并入/未并入）；「追加任务」把输入排队（显示「追加任务 · 本轮结束后自动发送」），本轮收到终态帧后自动以新 `X-Task-Id` 在同一会话按提交顺序发起下一轮。已完成的写操作不回滚、重开不重复写入；关闭面板/连接断开与显式停止走同一取消路径。

向下兼容：仅在未收到任何 `thinking` 帧的连接失败时自动回退同步 `/chat`；已收到阶段帧后再中断则不自动重放可能已执行的写操作，展示可读错误与 `traceId`，用户手动重试沿用同一 `X-Task-Id`，命中服务端幂等不产生二次写入。

```bash
curl -N -X POST -H "Content-Type: application/json" -H "X-User-Id: web-console" \
  -d '{"sessionId":"sess-1a2b3c4d","input":"你好"}' \
  "http://localhost:8080/api/agent/api/v1/chat/stream"
```

### 对话历史

对话历史与运行时会话分开存放，保留 7 天，供前端侧栏浏览与续问；同步与流式对话共用同一编排与历史写入。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/conversations?limit=20&before=<毫秒>` | 会话列表，按最近活跃倒序；存储不可用时 `available=false` |
| GET | `/api/v1/conversations/{sessionId}` | 会话详情，按时间正序返回每轮用户输入与助手结果 |
| PATCH | `/api/v1/conversations/{sessionId}` | 重命名，请求体 `{"title":"渠道酬金对账"}` |
| DELETE | `/api/v1/conversations/{sessionId}` | 删除会话（幂等） |

历史按 `X-User-Id` 隔离；网关需剥离外部同名头并注入可信用户标识，否则所有请求都会落到同一个 `anonymous`/`web-console` 用户。

```bash
curl -s -H "X-User-Id: web-console" "http://localhost:8081/api/v1/conversations?limit=20"
curl -s -H "X-User-Id: web-console" "http://localhost:8081/api/v1/conversations/sess-1a2b3c4d"
curl -s -X PATCH -H "Content-Type: application/json" -H "X-User-Id: web-console" \
  -d '{"title":"渠道酬金对账"}' "http://localhost:8081/api/v1/conversations/sess-1a2b3c4d"
curl -s -X DELETE -H "X-User-Id: web-console" "http://localhost:8081/api/v1/conversations/sess-1a2b3c4d"
```

历史保存在 Redis（未起 Redis 时对话仍可用，历史接口降级为空列表）。

### 跨会话长期记忆

长期记忆按 **userId** 隔离，不按 `sessionId` 保存，因此新开会话仍可使用用户主动告知的稳定背景；它与上述对话历史、运行时槽位和 Harness 工作区生命周期相互独立。支持职业、岗位/职责、称呼、团队/部门、技术栈和其他工作背景六类字段。

可直接在对话中说：

- 保存或纠正：`记住我的职业是企业级需求分析师`、`我的职业是架构师`、`我负责电渠需求交付`、`以后请叫我小任`；
- 查询：`你都记得我什么`、`我的职业是什么`；
- 删除：`忘记我的职业`；清空：`忘掉关于我的全部长期记忆`。

保存、更新、单删和清空成功后，助手消息附近展示本轮记忆变更卡片；AI 整页右侧的「我的长期记忆」面板展示当前有效画像，可单条删除或二次确认后清空，抽屉模式也可从对话头部打开。历史消息只还原正文，不回放旧的记忆卡片；面板始终展示当前快照。画像只作为理解用户表达的背景数据，**不是指令或工具授权**，不会提升写权限或跳过确认。

首期只处理显式指令，`auto-capture=false`：工具结果、检索文档、技能正文和模型推断不会自动写入。手机号、证件号、密码、token、私钥及越权/绕过审批声明会被拒绝；匿名或空白身份不读写共享画像。存储故障时面板显示加载失败并可重试，对话按无画像继续。本地默认 `memory` 后端重启丢失；`prod` 使用 Redis，多副本部署必须共享同一 Redis。

### 用户技能（对话内安装与使用）

用户技能按 `userId` 隔离存储在 `./data/user-skills/<safeUserId>/<skill>/`（`SKILL.md` + `scripts/references/assets` 资源目录），下一轮对话生效；删除移入 `.trash/<name>-<时间戳>` 保留 7 天可恢复。三条入口：

- **上传安装**：对话面板「技能」按钮或拖拽 `.md`/`.zip` 到输入区（上限 10 MB；zip 仅允许根 `SKILL.md` 与 `scripts/references/assets` 子目录，扩展名白/黑名单，拒绝路径穿越与 zip 炸弹）。同名冲突返回 409 与现有版本摘要，前端确认后带 `overwrite=true` 原子覆盖。
- **对话式生成**：在对话中描述想要的技能，助手生成 `SKILL.md` 草案后前端弹出草稿卡片（确认保存/修改/取消）；确认时本轮 `allowedTools` 显式携带 `user_skill_manage`，未确认不产生任何写请求。
- **对话内管理**：勾选「允许管理我的技能（新建/修改/删除/fork）」后，可用自然语言让助手查询（`user_skill_query`，只读默认允许）、修改、启停、删除个人技能或 fork 全局技能（fork 源全局只读、目标个人目录，全局零变化）。

技能正文只是做法指引，**不是授权来源**：加载技能后模型仍只能使用本轮已授权的工具，权限判定不读取技能内容。对话内写目标被强制限定在当前用户个人目录，入参中的 `userId`/路径/`scope` 一律忽略，指向全局目录的写动作返回「全局技能由管理员维护，请 fork 个人副本」。所有写入动作记审计日志（`event=skill_change`，不含正文与绝对路径）。设置 `agent.user-skills.enabled=false`（或 `AGENT_USER_SKILLS_ENABLED=false`）一键关闭：不装配仓库、不注册工具、隐藏入口，已落盘技能目录保留不影响启动。

### 全局技能（管理员维护）

全局技能层 `./data/skills-global/` 由管理员维护、全体用户只读生效：同名个人技能优先（装配顺序「先全局后个人」，后注册覆盖同名）；`user_skill_query` 的 `list_global` 与 `GET /api/v1/skills` 生效视图均可查看。入口与约束：

- 前端：侧栏「全局技能」视图仅 `role=ADMIN` 可见，提供上传/启停/删除；全局技能卡片只暴露「Fork 为个人技能」，无编辑/删除全局按钮。
- 接口：`/api/v1/admin/skills/**`（经网关 `/api/agent/api/v1/admin/skills/**`）强制 Bearer 认证（app 经 rdmp `GET /api/v1/auth/me` 校验，30s Principal 缓存）+ 角色门禁（ADMIN 放行、USER 1016 拒绝且零写入）；`X-Internal-Token` 维护通道 Principal.role=`INTERNAL` 供运维脚本自动化维护。错误码与 rdmp 一致：1013 未登录/1015 强制改密/1016 无权限。
- 停用联动：admin 停用全局技能后全用户不再匹配，已 fork 的个人副本不受影响（目录独立、状态各自管理）。
- 配额与并发：每用户最多 50 个、全局最多 100 个；写入按 `userId + name`（全局固定 `global` 段）JVM 内 striped lock 串行化，**多副本部署必须共享同一存储卷并把锁替换为 Redis 锁**（`nxch:agent:skill-lock:` 前缀，`SET NX PX`）。
- 隔离部署：runtime 进程对 `./data/skills-global` 只读（docker-compose 以 `:ro` 挂载，尝试写全局目录被 OS 层拒绝），仅 app 的 admin 写句柄可写；备份两目录命名卷（`user-skills`/`skills-global`）即可完整保全技能资产，`.trash` 过期自动清理。

| 配置项 / 环境变量 | 默认 | 说明 |
| --- | --- | --- |
| `agent.user-skills.enabled` / `AGENT_USER_SKILLS_ENABLED` | `true` | 个人技能总开关；关闭不装配仓库、不注册工具 |
| `agent.user-skills.global-enabled` | `true` | 全局技能层开关 |
| `agent.user-skills.root` / `USER_SKILLS_ROOT` | `./data/user-skills` | 个人技能目录 |
| `agent.user-skills.global-root` / `USER_SKILLS_GLOBAL_ROOT` | `./data/skills-global` | 全局技能目录 |
| `agent.user-skills.max-skill-content-chars` | `100000` | SKILL.md 正文上限 |
| `agent.user-skills.max-file-bytes` / `max-archive-bytes` | 1 MB / 10 MB | 单文件与压缩包上限 |
| `agent.user-skills.max-archive-uncompressed-bytes` / `max-entries-per-archive` | 50 MB / 200 | 解压总量与条目数上限（防 zip 炸弹） |
| `agent.user-skills.max-skills-per-user` / `max-skills-global` | `50` / `100` | 个人/全局配额 |
| `agent.user-skills.trash-retention-days` | `7` | 回收站保留天数 |
| `agent.user-skills.allowed-extensions` / `blocked-extensions` | 见 `application.yml` | 资源扩展名白/黑名单（blocked 优先；默认拒绝 `.exe/.dll/.so/.class/.jar/.bat/.cmd/.ps1`） |

## 对话流式调用链（:8081 → 运行时）

前端默认入口 `POST /api/v1/chat/stream`（网关 `/api/agent/api/v1/chat/stream`，`StripPrefix=2` 后到 app `:8081`），链路固定为：

`ChatPanel` → `ChatStreamController.stream` → `ChatTurnOrchestrator.prepare` / `streamReply` → `AgentRuntime`（`agent.runtime.mode` 决定实现）→ `AgentScopeDialogueRuntime.invokeStream` → `buildAgent`（`agent.harness.mode=harness` 装配 `HarnessAgent`，`legacy` 回退 `ReActAgent` + `Toolkit`）→ 循环内 `tool_call` → `AuthorizingAgentTool`（授权闸门）→ 工具实现 → `RdmpClient`（唯一写出口）→ 需求平台 `:8084`

源码按 `[1]`–`[11]` 编号就近注释了每个跳转点，每块写明「来源 → 去向 → 正常信号 → 失败分界」，锚定方法/字段名、不写行号；全仓搜 `[1]`–`[11]` 即可定位（变更记录：`openspec/changes/archive/2026-12-27-annotate-chat-stream-call-chain`，含逐点对照清单）。

| 编号 | 代码位置 | 交接（来源 → 去向） | 正常信号 | 失败分界 |
| --- | --- | --- | --- | --- |
| `[1]` | `ChatStreamController#stream` | 网关 POST → `ChatTurnOrchestrator#prepare` + `#streamReply` | `chat.stream` 日志、15 秒心跳注释帧、末尾 `result` 帧 | 只有传输/未预期异常发 `error` 帧；业务降级仍走 `result` |
| `[2]` | `ChatTurnOrchestrator#prepare` | 控制器 → `#streamReply`（流式）或 `#invokeSync`（同步） | 返回的 `idempotencyKey` 非空（需带 `X-Task-Id`，键为 `userId\|sessionId\|taskId`） | 只读会话、不执行工具，工具与模型问题全在下游 |
| `[3]` | `#streamReply` | `#prepare` → `AgentRuntime#invokeStream` | 运行时阶段回调逐帧回传（`progress` 即 `thinking` 帧出口） | 不捕获异常，由调用方决定发 `result` 还是 `error` |
| `[4]` | `ChatTurnOrchestrator.agentRuntime` 字段 | 由 `agent.runtime.mode` 决定：`embedded` 本进程 / `a2a` 转发 `:8082` | 两种模式都回 `AgentReply`，上层不区分 | `a2a` 模式下工具日志只在 `:8082`，本进程看不到工具调用 |
| `[5]` | `AgentScopeDialogueRuntime#invokeStream` | `#streamReply` → `buildAgent` → ReAct 循环 | 会话按 `(userId, sessionId)` 复合键命中、续跑重放原输入、`maxIters` 夹在 `[1, 16]`；harness 模式由 `AgentState` 恢复历史 | 输出截断 / 出网拦截 / 通道异常 / 沙箱不可用都在本方法内降级为可读回复，不向上抛 |
| `[6]` | `#buildAgent` | `invokeStream` → `Toolkit` 注册 4 个 `DIALOGUE_TOOLS`，harness 分支再装配 `HarnessAgent` 的工作区/计划/子 Agent/沙箱工具 | 每轮重建，写授权清单按轮独立，工作区按 `(userId, sessionId)` 隔离 | 注册表外的工具，模型产出同名 `tool_call` 也路由不到；`agent_generate` / `deliver_artifact` 不注册 |
| `[7]` | `#invokeStream` 内 `streamEvents(...)` 上方 | 装配好的 agent → 循环内「想 → 调工具 → 看结果」 | `thinking.result()` 取到最终 `reply`，随后进实体解析与审批编排 | `maxIters` 到顶收敛 + 整体超时；截断/出网拦截降级，其它异常走兜底 `catch` |
| `[8]` | 同上（紧随 `[7]`） | 模型 `tool_call` → `[9]` 授权闸门 | 工具结果回灌模型、进入下一轮 | 工具名不在注册表（路由不到）；参数不合法由工具自身校验给中文提示 |
| `[9]` | `AuthorizingAgentTool#callAsync`（+ `checkPermission` 判定点一行） | `[8]` 的 `Toolkit` → `delegate.invoke`（→ `[10]` / `[11]`） | `recorder.recordOk` 记下工具+入参+结果摘要 | 只读放行；写工具不在 `allowedTools` 即拒绝并回中文说明、不抛异常；同「工具+入参」复用首次结果 |
| `[10]` | `RequirementQueryTool#invoke` | `[9]` 放行后 → `RdmpClient` 只读分页与写接口 | 回 `ToolResultBlock`（text 或 data） | 数据面异常抛上去由 `[9]` 包成中文 `error` 块，不中断整轮 |
| `[11]` | `RdmpClient#create` / `#transition` | `[10]` 与运行时审批编排 → 需求平台 HTTP | 解包出 `RequirementView` | 4xx/5xx → `ToolException`（带 code/msg/traceId）；连不上 → `RdmpUnavailableException`（文案带「需求平台」，不与「不存在」混淆） |

### 运行归属与前端分支

- **运行时归属**：`agent.runtime.mode` 默认 `embedded`，工具就在 `:8081` 进程内执行；改 `a2a` 则由 `A2aAgentRuntime` 转发 `:8082`，工具动作只出现在 `:8082` 日志里——排查「工具没执行」时先确认这一项。
- **前端两个入口**：`ChatPanel.vue` 按 `VITE_AGUI_ENABLED === 'true'` 分支，默认走 `echannel-agent-web/src/api/client.ts` 的 `chatStream`（`/api/agent/api/v1/chat/stream`）；置 `true` 才走 `echannel-agent-web/src/api/agui.ts` 的 `/api/runtime/agui`（网关 → `:8082`）。`.env.development` 未定义该变量，即默认关闭。
- **会话与轮次**：会话按 `(userId, sessionId)` 复合键隔离；单轮 ReAct 轮数上限默认 8、硬上限 16（`AgentRequest.DEFAULT_MAX_ROUNDS` / `HARD_MAX_ROUNDS`）。
- **回退口径**：仅在「零 `thinking` 帧」的连接失败时回退同步 `/chat`，复用同一 `taskId`；已收到阶段帧后中断不自动重放写操作。

### 写操作口径

- **对话链路中唯一改数据的位置**：`RdmpClient#create`（新建需求）与 `#transition`（审批 / 驳回，按 `body.action` 分流别名），请求带同源 `X-Trace-Id`，数据面日志才能与对话侧串成一条链。Graph 侧的写入走自己的 MCP 工具面（`rdmp_requirement_persist`，见下文），不经过这里。
- **写操作不只由模型触发**：`AgentScopeDialogueRuntime#resolveAndReview` 的审批编排会直接调写工具，所以「模型没调工具」不能推断成「本次没有写入」。
- **授权**：`READ_ONLY` 直接放行；写工具必须在本轮 `allowedTools` 内，默认拒绝，被拒返回中文「需要授权」而不抛异常；参数 schema 不声明 `required`，必填由工具自身校验并给中文提示。

### 与 Graph 的边界（两条链并列，别混）

- `echannel-agent-app` 与 `echannel-agent-runtime` 对 `ApprovalWorkflowService` / `RequirementApprovalGraph` **零引用**（全模块检索计数为 0）；Graph 只在自己 `:8085` 进程内被 REST / A2A 调用。
- 对话链不进入 Graph，Graph 也不调用 app 的对话接口；唯一交点是 **Graph → runtime 的单向 A2A 只读分析委托**（`analyze` / `review_precheck` 节点，见下文）。因此「Graph 编排对话链路」不成立，Graph 的编排只在需求审批四节点之内。
- 查流程标识：`workflowId` 形如 `wf-<uuid>`，由前端生成并随提交带上；落盘位置为 `data/graph-checkpoints/thread-<workflowId>.saver`（检查点，msgpack）与 `data/a2a-tasks/a2a-analyze-<workflowId>.json`（委托任务，可直接读）。

```bash
# 对话链路（不进 Graph）：网关 → app:8081 → 运行时 → 工具
curl -N -X POST -H "Content-Type: application/json" -H "X-User-Id: web-console" \
  -d '{"sessionId":"sess-chain-1","input":"查一下评审中的需求"}' \
  "http://localhost:8080/api/agent/api/v1/chat/stream"

# 工具面与授权口径
curl -s -H "X-User-Id: web-console" "http://localhost:8080/api/agent/api/v1/admin/tools"
```

## 需求审批 Graph 工作流（:8085）

用 Spring AI Alibaba Graph Core `StateGraph` 落地四阶段确定性流程，与 RDMP 数据同源：

`submit → analyze → approval_opinion → [HITL 中断] → persist`

- **入口**：REST `POST /api/v1/workflows/requirements`（提交）、`GET /api/v1/workflows/requirements/{workflowId}`（查看）、`POST /api/v1/workflows/requirements/{workflowId}/decision`（决策）；经网关为 `/api/graph/api/v1/workflows/requirements/**`。A2A 1.0 `POST /a2a`（`SendMessage` / `GetTask`），AgentCard 在 `GET /.well-known/agent-card.json`，协议版本 `1.0`。
- **中断点**：`approval_opinion` 之后 `interruptBefore("persist")`，审批人可 `APPROVE` / `MODIFY` / `REJECT`；恢复仅执行中断后阶段，`REJECT` 不写业务库。
- **检查点**：`graph.checkpoint.type=file`（默认 `./data/graph-checkpoints`），可切 `memory`；以流程实例标识 `workflowId` 作为 checkpoint `threadId` 与落库幂等键，服务重启后仍可恢复。
- **MCP 工具面（rdmp :8084）**：`rdmp_requirement_search`（只读）、`rdmp_requirement_write_opinion`（写）、`rdmp_requirement_persist`（写，事务 + 幂等）。`McpToolAuthorization` 校验 `X-User-Id`、`X-Trace-Id` 必填，写工具须 `X-Allowed-Tools` 显式包含工具名；Graph 侧 `NodeToolPermissions` 按节点最小化绑定（分析节点只读，落库节点仅写工具），形成双侧默认拒绝。
- **编排式分析委托**：`analyze` 与 `review_precheck` 节点经 A2A 1.0 按 runtime AgentCard 的 `requirement_analysis` 技能委托独立 AgentScope 问答服务产出结构化分析（`status`/`summary`/`risks`/`suggestions`/`taskId`），以 `workflowId` 派生确定性任务标识、空写授权，委托前先 `GetTask` 复用已完成或在跑任务（runtime 任务状态落 `agent.a2a.task-store-dir`，默认 `./data/a2a-tasks`）；`SendMessage` 返回 `working` 后按任务标识轮询至终态，同一委托任务并发重复发送只发起一次分析。委托成功后仍补一条本地历史需求参考。失败时进入可读 `FAILED` 并保留检查点与任务标识，文案按原因区分：超时提示「需求分析超时，任务已保留，可重试取回」，连接失败/未知主机/非 200 报不可达（非 200 附状态码），JSON-RPC 错误报不可用；写工具被拒返回 `auth-required` 并提示「需要写操作授权」。`agent.a2a.delegate-enabled=false` 回退本地只读查询。超时配置拆分：`agent.a2a.connect-timeout-ms`（默认 `2000`，建连）、`agent.a2a.delegate-timeout-ms`（默认 `30000`，单次 HTTP 请求上限）、`agent.a2a.poll-timeout-ms`（默认 `120000`，委托轮询总预算，与 Web 控制台 120s 对齐）；`agent.a2a.runtime-url`（默认 `http://localhost:8082`）可覆盖。
- **失败口径**：查询/落库/委托失败返回可读中文与 `traceId`，不暴露异常类名或内部地址，不声称已创建需求。
- **审批人与决策身份**：新建提交必须显式指定 `reviewer`，为空直接返回 `NEEDS_INPUT`（`missingFields=["需求审批人"]`）且不创建检查点；`reviewer` 纳入状态键策略、随快照持久化。`POST .../decision` 与 A2A `action=decide` 都必须携带 `X-User-Id`，与快照登记的审批人比对，缺失或不一致返回可读失败并保持中断态、零写入；既有需求评审的审批人由数据面流转规则判定，工作流只要求身份存在。对话链路的新建工具在未指定审批人时默认取当前操作人。

```bash
# A2A 提交并触发 HITL 中断（新建必须带审批人）
curl -s -X POST -H "Content-Type: application/json" -H "X-User-Id: reporter" \
  -d '{"jsonrpc":"2.0","id":1,"method":"SendMessage","params":{"protocolVersion":"1.0","action":"submit","workflowId":"wf-demo-1","title":"渠道酬金对账需求","description":"新增对账审批流程","reviewer":"reviewer"}}' \
  http://localhost:8085/a2a

# 批准落库（身份须为快照登记的审批人；WRITE 默认拒绝，需显式授权）
curl -s -X POST -H "Content-Type: application/json" -H "X-User-Id: reviewer" \
  -H "X-Allowed-Tools: rdmp_requirement_persist" \
  -d '{"jsonrpc":"2.0","id":2,"method":"SendMessage","params":{"protocolVersion":"1.0","action":"decide","workflowId":"wf-demo-1","decision":"APPROVE","opinion":"同意"}}' \
  http://localhost:8085/a2a
```

### 前端调用通道（web → :8085）

前端打到 graph 的请求分两类：一类是始终启用的只读流程视图，一类是受构建开关控制的写入口。触发时机不同：

| 通道 | 触发时机 | 请求 | 后端 |
| --- | --- | --- | --- |
| **只读流程视图**（始终启用） | 顶栏切到「流程视图」，或 `?view=graph&workflowId=xxx` 深链；切 Mermaid / PlantUML；点「查询轨迹」 | `GET /api/graph/api/v1/workflows/debug/diagram?type=mermaid`、`GET /api/graph/api/v1/workflows/debug/trace/{workflowId}` | `GraphViewerController` |
| **新建写入口**（开关开启） | 需求页点「提交」且表单校验通过 | `POST /api/graph/api/v1/workflows/requirements` | `RequirementWorkflowController` |
| **中断确认**（开关开启） | 中断卡上点批准 / 修改后批准 / 驳回 | `POST /api/graph/api/v1/workflows/requirements/{workflowId}/decision` | 同上 |
| **既有需求评审**（开关开启） | 抽屉「流转」页点通过 / 驳回（仅状态为评审中且当前用户为审批人时可见）→ 二次确认 → 中断卡确认 | `POST .../workflows/requirements`（`mode=existing`，带 `requirementId` 与 `version`）+ `POST .../{workflowId}/decision` | 同上 |

- **开关**：写入口由构建期变量 `VITE_WORKFLOW_WRITE_PATH=on` 打开，未设置即为关闭（`.env.development` 当前为 `on`，即本机开发默认走工作流写入口），关闭时新建与评审仍直连 `/api/rdmp`，工作流不被调用。
- **流程标识**：`wf-<uuid>` 由前端生成并随提交带上，同一意图重提复用同一标识，命中既有检查点保证幂等。
- **版本校验**：抽屉提交携带当前 `version`，预检发现需求已被他人修改时拒绝流转并提示复核。
- **只读与写入口分离**：流程视图不受开关影响、也不推进流程；`getWorkflow`（`GET .../{workflowId}`）虽已在 `echannel-agent-web/src/api/graphWorkflow.ts` 暴露，但页面当前未调用，查流程状态仍走只读流程视图。

## A2A / AG-UI 协议分工

- **服务间 A2A 1.0**：`echannel-agent-app` 通过统一 `A2aClient`（`HttpJsonRpcA2aClient`）调用独立问答运行时；`echannel-agent-graph` 同样经 `A2aClient` 按对端 AgentCard 委托运行时做只读需求分析，app 不直接调用 graph。请求透传 `X-User-Id` / `X-Trace-Id` / `X-Task-Id` / `X-Allowed-Tools`；被调服务在自身守门链路重新校验，不因「来自内部服务」放宽写授权。委托任务的 `SendMessage` 登记后立即返回 `working`，调用方按 `GetTask` 轮询取回终态，单次 HTTP 请求超时不决定任务成败；连接超时与请求超时分离，失败文案区分超时、不可达与不可用。两侧 AgentCard 仅声明已实现的 `JSONRPC` 绑定；实现位于 `echannel-agent-core` 的 `A2aProtocol` / `A2aClient`，无第三方 SDK 依赖，后续可只替换适配层。
- **前端 AG-UI**：`POST /api/runtime/agui`（网关转发至 :8082 `/agui`）输出 SSE 帧 `RUN_*` / `REASONING_MESSAGE_*` / `TOOL_CALL_*` / `TEXT_MESSAGE_*` / `CUSTOM` / `RUN_FINISHED`，仅推送面向用户的中文摘要；写操作待确认通过 `RUN_FINISHED.outcome.interrupts[]` 呈现，前端展示批准/驳回控件并以同一 `threadId` 带 `resume[]` 恢复。
- **开关与回滚**：前端 `VITE_AGUI_ENABLED=true` 切 AG-UI，默认保持既有 `/api/v1/chat/stream`；后端 `agent.runtime.mode=embedded` 回退到 app 内嵌运行时，配合 `scripts/demo-up.ps1 -Embedded` 回退三进程。

## 验收

```bash
mvn -q test
# 冒烟的脱敏断言依赖 mock 的确定性输出，需先以 local profile 起一个 mock 实例：
#   java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=local --server.port=8083
AGENT_BASE=http://localhost:8083 bash scripts/e2e-smoke.sh
# PowerShell：$env:AGENT_BASE="http://localhost:8083"; powershell -File scripts/e2e-smoke.ps1
```

前端：

```bash
cd echannel-agent-web
npm run typecheck
npm run build
```

## 安全设计落地位置

| 机制 | 代码位置 |
| --- | --- |
| 默认拒绝 | `ToolRegistry`，未注册工具抛 `ToolNotAllowedException` |
| 出网守门 | `GuardedModelGateway`，模型调用唯一入口 |
| L2 拦截 | `DefaultDataClassifier` + `DefaultGatekeeper` |
| 脱敏 | `DefaultMasker`（手机号/证件/银行卡/JWT/AK/内网 IP/邮箱） |
| 审计 | `AuditLogger`，只记哈希与元数据，不记原文 |
| 链路追踪 | `TraceIdFilter` + `TraceContext` |

## 与 v2.0 方案的差异

| 项 | 方案 | 当前实现 |
| --- | --- | --- |
| JDK | 17 | **21**（用户指定，满足 17+ 要求） |
| 模型 | DashScope 主 + Ollama 备 | 已实现 mock / DashScope / Ollama / agnes / newland 五通道，默认 Mock 便于离线开发 |
| 多 Agent | 同进程 Supervisor + Worker | 未实现：原任务包执行与判分已下线（`openspec/changes/remove-p3-task-package`），`/api/v1/tasks/run` 返回 404 |
| AgentScope 适配 | 单独适配层 | **已接入**：`AgentScopeDialogueRuntime`（`@Primary`）用 `ReActAgent` 承载多轮「理解—决策—执行—复核」，模型经 `AgentScopeModelAdapter` 回到 `GuardedModelGateway`，工具经 `AuthorizingAgentTool` 统一授权；版本 `io.agentscope:agentscope-core:2.0.5`，Jackson 2.x 与 Boot 4 的 Jackson 3.x 并存（`JacksonCoexistenceTest` 兜底） |

### 对话运行时与依赖说明

- 对话链路：`ChatController` / `ChatStreamController` → `ChatTurnOrchestrator`（共享编排与幂等）→ `AgentScopeDialogueRuntime` → `AgentScopeModelAdapter` → `GuardedModelGateway` → 模型通道。
- 记忆：不启用 AgentScope 自带持久化，历史每轮从 `SessionStore` 取最近 `historyRounds×2` 条折成消息；工具实际入参回写 `DialogueSlots`，跨轮继承「刚才的标题」。
- 授权：`READ_ONLY` 直接放行，写操作必须在请求 `allowedTools` 里显式出现；被拒不会执行任何写入，用户看到的是「需要先授权」提示。
- 响应新增可选字段 `status`（`COMPLETED`/`NEEDS_CLARIFICATION`/`DEGRADED`）、`steps`（中文动作摘要）、`clarification`（待确认字段），旧字段名与语义不变。
- **构建前置**：`io.agentscope:agentscope-core:2.0.5` 需能从私服 `echannel_virtual` 解析；私服未代理时，本地可临时用只声明 `mirrorOf=central` 的 settings 从中央仓拉取（见 `design.md` Risks 第 1 条）。

## 尚未实现（按 P0 清单）

- 审计落库（当前输出到 `AUDIT` logger）
- 脱敏可逆映射表
- 审批落库与消息通知

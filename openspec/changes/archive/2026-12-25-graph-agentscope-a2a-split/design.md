# Design

## Context

见 `proposal.md` 的 Why。当前事实约束如下：

- 技术基线：JDK 21、Spring Boot 4.0.8、Spring Cloud 2025.1.3、Jackson 2.x/3.x 并存（`JacksonCoexistenceTest` 兜底）、`io.agentscope:agentscope-core:2.0.5`。
- 进程拓扑：`echannel-agent-gateway`（:8080，`/api/agent/**` 与 `/api/rdmp/**` 各 `StripPrefix=2`，`/api/agent/**` 令牌桶 10/5 rps）、`echannel-agent-app`（:8081，承载 `AgentScopeDialogueRuntime` 与 `/api/v1/chat`、`/chat/stream`）、`echannel-agent-rdmp`（:8084，需求/审批/历史/字典与 MySQL + MyBatis-Flex）、Vue 前端（:5173）。启动入口 `scripts/demo-up.ps1`。
- 运行时现状：`AgentScopeDialogueRuntime` 通过 `AgentScopeModelAdapter` 回到 `GuardedModelGateway`，工具经 `AuthorizingAgentTool` 与 `ToolRegistry.require` 默认拒绝，记忆落在 `SessionStore`（memory/redis）与 `ConversationHistoryStore`（Redis），槽位由 `DialogueSlots` 承载；不启用 AgentScope 自带持久化。
- 安全现状：`TraceIdFilter` 注入 `X-Trace-Id`/`X-Task-Id`/`X-User-Id`；出网脱敏与 L2 拦截只在 `GuardedModelGateway`；WRITE 工具须 `allowedTools` 显式授权。
- 进行中的变更：`agentscope-thinking-display`（自定义 SSE `thinking`/`result`/`error` 帧 + `ChatTurnOrchestrator` 幂等 + 前端折叠区）尚有余量未收口，与 AG-UI 事件流在职责上重叠。
- 外部版本事实：`spring-ai-agent:0.8.1` 的 A2A 服务端传输（JSON-RPC / HTTP+JSON / gRPC）对齐 Spring Boot 4.2.x + Spring AI 2.1.x，A2A 协议版本为 `1.0`（`SendMessage`/`GetTask`）；`spring-ai-alibaba-graph-core` 提供 `StateGraph`、checkpoint、streaming、HITL 与 MCP 节点；AgentScope Java 2.0 的 A2A / AG-UI 以扩展模块或 Spring Boot starter 提供。
- 内网 Maven 私服 `echannel_virtual` 对新坐标的代理情况未验证，历史上 `agentscope-core` 曾需临时切中央仓解析。

### 依赖可得性实测结论（任务 1.1，2026-12-24）

私服 `http://artifact.nc.rdcloud.4c.hq.cmcc:80/artifactory/echannel_virtual` 的 **metadata 接口（`maven-metadata.xml`）返回 HTTP 502**，但**制品 GET 正常**——基线升级构建中 Boot 4.2.1、Spring Cloud 2026.0.1、Gateway 5.1.1 的 jar/pom 均由私服成功下载。因此私服可解析已知版本坐标，只是「按版本号自动选最新版」不可用；新坐标首次引入时需在中央仓或私服元数据恢复后确认。下表为经 `mvn dependency:get` 实测与中央仓元数据核对的结果：

| 坐标 | 版本 | 可得性 | 说明 |
| --- | --- | --- | --- |
| `org.springframework.boot:spring-boot-dependencies` | 4.2.1 | 中央仓可得 | 现为 4.0.8；升级需连带 Spring Cloud |
| `org.springframework.cloud:spring-cloud-dependencies` | 2026.0.1 | 中央仓可得 | 现为 2025.1.3（对表 Boot 4.0.x）；2025.1.6 为 2025.1.x 末版 |
| `org.springframework.ai:spring-ai-bom` | 2.1.1 | 中央仓可得 | 现为 2.0.0；Spring AI 2.1.0 的 autoconfigure 模块对表 Boot 4.2.0 |
| `com.alibaba.cloud.ai:spring-ai-alibaba-graph-core` | 2.1.0.1 | 中央仓可得 | 依赖 Spring AI 2.1.0、Jackson 2.21.8、Reactor 3.9.0 |
| `com.alibaba.cloud.ai:spring-ai-alibaba-bom` | 2.1.0.1 | 中央仓可得 | 与 graph-core 配套 |
| `com.alibaba.cloud.ai:spring-ai-alibaba-agent-framework` | 2.1.0.1 | 中央仓可得 | A2A 支持随此模块 |
| `com.alibaba.cloud.ai:spring-ai-alibaba-starter-a2a-nacos` | 2.1.0.1 | 中央仓可得 | 依赖 Nacos 注册中心 |
| `io.agentscope:agentscope-extensions-agui` | **2.0.5** | 中央仓可得 | 与项目现有 `agentscope-core:2.0.5` **同版本**，无需升级 AgentScope |
| `io.agentscope:agentscope-agui-spring-boot-starter` | 2.0.5 | 中央仓可得 | 依赖 `spring-boot-starter-web/webflux:4.0.3`，与现 Boot 4.0.x 同线 |
| `io.agentscope:agentscope-a2a-spring-boot-starter` | 2.0.5 | 中央仓可得 | 依赖 `spring-boot-starter-web:4.0.3`；含 a2a client/server 扩展 |
| `org.a2aproject.sdk:*` | 1.4.0.Final | 中央仓可得 | A2A Java SDK，可直接实现 A2A 1.0 服务端/客户端 |
| `org.springframework.agent:spring-ai-agent` 及 `-a2a-server-autoconfigure` / `-a2a-server-jsonrpc` / `-a2a-server-httpjson` / `-a2a-client` | 0.8.1 | **不可得** | 中央仓、Spring milestone 与 snapshot 仓均 404；该工程仍在 `spring-projects-experimental/spring-ai-agent` 孵化，尚未发布 |

**结论**：原设计 D3 依赖的 `spring-ai-agent:0.8.1` A2A 服务端传输**当前无法获取**，需按下述替代方案落地；其余坐标（含 Graph Core 与 AgentScope A2A/AG-UI 扩展）均可解析。

### 实施偏差记录（2026-12-25）

- `io.agentscope:agentscope-a2a-spring-boot-starter:2.0.5` 的传递依赖在当前网络下 10 分钟仍无法解析完毕（中央仓直连超时），`org.a2aproject.sdk` 亦未引入。
- 最终落地为 `echannel-agent-core` 中的**零第三方依赖标准协议实现**：`A2aProtocol`（AgentCard / A2aTask / JSON-RPC 2.0 契约）、`A2aClient`、`HttpJsonRpcA2aClient`（JDK HttpClient）、`AguiProtocol`、`AguiEventMapper`、`AguiRuntimeEndpoint`。协议语义与 A2A 1.0 / AG-UI 帧规范对齐，后续可只替换适配层而不改调用方与前端。
- Graph 检查点最终使用 `FileSystemSaver`（默认 `./data/graph-checkpoints`），可选 `MemorySaver`；未引入 Redis/MySQL checkpoint 存储。
- `echannel-agent-runtime` 需被 `echannel-agent-app` 依赖，其可执行 jar 使用 `<classifier>exec</classifier>`（主 artifact 保留普通 jar），避免 `repackage` 覆盖主 artifact。

## Goals / Non-Goals

**Goals:**

- 用显式状态图交付一条真实可运行、可中断、可恢复的需求审批流程，并与现有 RDMP 数据同源。
- 把多轮思考问答运行时从 `echannel-agent-app` 抽出为独立进程，对外 `/api/v1/chat` 契约、会话历史、守门与授权语义不变。
- 服务间互联与前端事件流使用标准协议，使任一框架替换的影响面收敛在单个进程。

**Non-Goals:**

- 不改 RDMP 业务表结构、需求状态机与现有 REST 契约；不新增认证体系（仍为内网演示，鉴权边界在网关）。
- 不在本期实现跨会话长期记忆、向量检索、多 Agent 市场或分布式调度。
- 不展示原始思维链、系统提示词、工具入参原文与异常类名；`qa-conversation-copy` 展示边界不放宽。
- 不把 A2A / AG-UI 同时用于同一条链路：服务间只用 A2A，前端只用 AG-UI。

## Decisions

### D1：五进程拓扑与清晰职责边界

```
                      +-------------+
   浏览器 (:5173) ---> | AG-UI 事件流 |
                      +------+------+
                             |
                     gateway :8080
                  /api/agent/**  /api/rdmp/**
                     |               |
       +-------------+               +----------------+
       v                             v                |
  app :8081                    rdmp :8084             |
  对话接入/编排/契约适配         需求/审批/历史/字典     |
       | A2A 1.0                     ^                |
       +----------> graph :8085 -----+ (MCP 工具面)    |
       |                                              |
       +----------> agentscope-runtime :8082 ---------+
                    多轮思考/多工具/长会话
```

- `app :8081` 保留 `ChatController`、共享编排、守门头透传与幂等入口，移除 `ReActAgent` 构建与工具执行职责；通过 A2A 客户端调用 `agentscope-runtime`，经 AG-UI 或既有 SSE 适配把事件回给前端。
- `agentscope-runtime :8082` 承载抽出的 `AgentScopeDialogueRuntime`/`AgentScopeModelAdapter`/`AuthorizingAgentTool`，共享 `SessionStore`、`ConversationHistoryStore` 与 `GuardedModelGateway` 的配置与实现。
- `graph :8085` 承载 `spring-ai-alibaba-graph-core` 的 `StateGraph` 与 MCP 客户端，负责确定性流程与 checkpoint。
- `rdmp :8084` 提供业务数据；新增受控 MCP 工具面供 Graph 节点调用，不改变既有 REST 契约。
- 备选：把 Graph 与 AgentScope 放在同一进程用 A2A 自调（否决：无法验证跨进程替换成本，且 HITL 状态耦合）；把 app 直接删掉由前端直连两服务（否决：`/api/v1/chat` 契约与网关限流口径会破坏）。

### D2：Graph 工作流建模与 HITL

- 用 `StateGraph` 定义四个显式节点 `submit → analyze → approval_opinion → persist`，共享 `OverAllState` 承载需求正文、分析结论、审批意见、流程实例标识与追踪上下文；每个节点完成后由 checkpoint saver 落快照。
- 在 `approval_opinion` 与 `persist` 之间设置 HITL 中断点：Graph `interrupt` 暂停并保存当前状态，审批人批准/修改/驳回后以流程实例标识 `resume`，只从中断点继续。
- 工具绑定按节点最小化：分析节点仅绑定只读 MCP 查询工具，意见/落库节点仅绑定其必需的写工具；所有写工具沿用 default-deny 与显式授权策略。
- 备选：`spring-ai-agent` 的 `ModelGraphAgent` 高层抽象（否决：本流程阶段确定，直接 `StateGraph` 更易审计中断点与状态字段）；自定义状态机手写持久化（否决：重复造 checkpoint 与恢复能力）。

### D3：A2A 1.0 服务间互联与版本基线

- 基线升级到 Spring Boot 4.2.1 + Spring AI 2.1.1（Spring AI Alibaba 2.1.0.1 对表 Boot 4.2.0）+ Spring Cloud 2026.0.1，使 Graph 模块可用 `spring-ai-alibaba-graph-core:2.1.0.1`。
- **A2A 实现采用零第三方依赖的标准协议层**（替代原计划的 `spring-ai-agent:0.8.1` 与 AgentScope A2A starter，见「实施偏差记录」）：
  - `echannel-agent-core` 提供 `A2aProtocol`、`A2aClient` 与 `HttpJsonRpcA2aClient`，运行时（:8082）与 Graph（:8085）各自发布 `/.well-known/agent-card.json` 与 `POST /a2a`，app 侧 `A2aAgentRuntime` 通过统一 `A2aClient` 调用；
  - 两者实现同一 A2A 1.0 规范，跨框架可互调；`spring-ai-agent` 正式发布后只替换适配层，不改契约与调用方。
- 首期启用 HTTP+JSON 与 JSON-RPC 两种绑定（AgentCard `supportedInterfaces` 显式声明），gRPC 作为后续可插拔绑定；`protocolVersion` 固定 `"1.0"`，JSON-RPC 方法用 `SendMessage`/`GetTask`，避免 0.3/旧方法名导致的静默 404 或 `-32601`。
- AgentCard 按服务单 Agent 发布在 `/.well-known/agent-card.json`；若后续单进程暴露多 Agent，切到 `/{agentName}/.well-known/agent-card.json` 并同步调用方发现路径。
- A2A 任务携带 `X-User-Id`/`X-Trace-Id`/`X-Task-Id` 与授权上下文；被调服务在自身守门链路重新校验，不把「来自内部服务」视为已授权。
- 备选：自定义 HTTP+JSON 契约（否决：丧失跨框架可替换性与 HITL 标准语义）；仅用 AG-UI 做服务间通信（否决：AG-UI 面向前端事件流，不承担 Agent 间任务语义）；仅依赖 `spring-ai-alibaba-starter-a2a-nacos`（否决：引入 Nacos 注册中心依赖，且当前 A2A 服务端已可得，无需额外注册中心）。

### D4：AG-UI 前端事件流与 HITL 恢复

- `echannel-agent-runtime` 通过 `AguiRuntimeEndpoint` + `AguiEventMapper` 暴露 `POST /agui` SSE 事件流：`RUN_STARTED`、`TEXT_MESSAGE_*`、`REASONING_MESSAGE_*`、`TOOL_CALL_*`、`CUSTOM`、`RUN_FINISHED`（`outcome.interrupts[]`/`resume[]`）、`RUN_ERROR`。
- 前端 `api/http.ts`/`api/client.ts` 新增 AG-UI 帧解析与 `runId`/`threadId`/`resume[]` 支持；`ChatPanel.vue` 把 `REASONING_MESSAGE_*` 与阶段摘要映射到既有 `ThinkingStep` 折叠区，保留「完成后自动收起、可手动回看、历史默认收起」语义。
- 写操作审批中断以 `RUN_FINISHED.outcome.interrupts[]` 呈现，前端展示批准/驳回控件并以同一 `threadId` 带 `resume[]` 恢复；中断前已完成的只读阶段不得重跑。
- 备选：沿用 `agentscope-thinking-display` 的自定义 SSE 帧（否决：与标准协议重复维护，且无标准 HITL 恢复字段）。

### D5：记忆、守门与授权同源

- 独立 `agentscope-runtime` 不引入新的会话持久化格式，继续通过 `SessionStore` / `ConversationHistoryStore` 接口读写 Redis（兼容 v1 编码），槽位仍由 `DialogueSlots` 承载；`memory` 与 `redis` 两种模式语义一致。
- 模型调用唯一出口仍是 `GuardedModelGateway`（出网检查、脱敏、审计、L2 拦截），禁止新增直连 `RawModelGateway`/`RestClient` 路径；工具仍经 `AuthorizingAgentTool` 与 `ToolRegistry.require` 默认拒绝。
- 备选：AgentScope 自带 `SessionService`/`AgentStateStore` 持久化（否决：与现有 Redis v1 会话和 `ConversationHistoryStore` 分裂，且会引入第二套 TTL 与审计口径）。

### D6：Checkpoint 与幂等存储

- Graph checkpoint 使用独立文件存储（`FileSystemSaver`，默认 `./data/graph-checkpoints`，`graph.checkpoint.type=file`，可选 `memory`），与 RDMP 业务表物理隔离，不改表结构；以流程实例标识 `workflowId` 作为 checkpoint `threadId`。
- 落库阶段以流程实例标识做幂等键，同一实例重复恢复只写一次需求与审批记录；checkpoint 中只保存可恢复状态，不落原始提示词或敏感入参原文。

### D7：先收口 `agentscope-thinking-display`

- 先完成该变更 4.2/4.3/5.x 的收口与归档（或将其自定义 SSE 帧收敛为本变更 AG-UI 适配器的内部实现），再启动独立服务迁移，避免两个变更并发修改 `ChatPanel.vue` 与 `AgentScopeDialogueRuntime`。
- 理由：该变更的 `ChatTurnOrchestrator` 幂等、`ThinkingEvent` 五阶段映射与前端折叠区是本变更 AG-UI 映射的直接输入，先落地可作为回归基线。

## Risks / Trade-offs

- **[依赖与版本升级风险]**：Boot 4.2 + Spring AI 2.1 + Spring Cloud 2026.0.1 + `spring-ai-alibaba-graph-core:2.1.0.1` 在内网私服 `echannel_virtual` 当前返回 502，且 `spring-ai-agent:0.8.1` 未发布、AgentScope A2A starter 传递依赖不可解析 → 已落地零第三方依赖标准协议层（见「实施偏差记录」），基线升级已全量单测通过，私服代理恢复后再评估替换为官方 SDK。
- **[A2A 实现可替换性]**：当前实现为零第三方依赖的标准 A2A 1.0 层 → 契约与传输封装在 `A2aProtocol` / `A2aClient`，`spring-ai-agent` 或 AgentScope starter 可用时只替换实现不改契约与调用方。
- **[跨进程 HITL 状态漂移]**：A2A 中断与 AG-UI 中断的标识体系不同，可能出现「前端已批准但 Graph/AgentScope 侧未恢复」 → 统一以流程实例标识 + 任务标识 + 线程标识做关联，恢复请求幂等，恢复后先核对 checkpoint/快照版本。
- **[跨进程延迟与 SSE 缓冲]**：多一跳 A2A 与 AG-UI 会增加首帧延迟，网关或代理缓冲会让流式退化成整段返回 → 复用 `Cache-Control: no-cache`、`X-Accel-Buffering: no` 与心跳机制，并经网关 `curl -N` 分段验证。
- **[安全暴露面扩大]**：A2A / AG-UI 端点默认无认证，新增两个监听端口 → 仅监听内网地址，由网关统一收口路由与限流，服务间调用复用现有头透传与被调侧守门校验；禁止直接暴露到外网。
- **[幂等与重复写入窗口]**：跨进程重试与中断恢复叠加时，同一写操作可能被执行两次 → 落库阶段以流程实例标识幂等，AG-UI/A2A 恢复沿用原任务与线程标识，写工具执行前校验幂等键。
- **[运维复杂度]**：演示从三进程变五进程，端口与内存占用上升 → 扩展 `scripts/demo-up.ps1` 的端口占用检查、健康等待与 `-Stop` 清理，保留单进程降级开关以便回归。
- **[双框架并存期维护成本]**：迁移期间 `app` 与 `agentscope-runtime` 共享同一运行时实现代码 → 先抽公共模块再切调用方，切换完成后删除 `app` 内嵌运行时代码，不做长期双份维护。

## Migration Plan

1. **阶段 0｜依赖与协议 spike**：验证 Boot 4.2 / Spring AI 2.1 / `spring-ai-agent:0.8.1` / `spring-ai-alibaba-graph-core` 解析与最小调用；确认 A2A 1.0 HTTP+JSON/JSON-RPC、AG-UI SSE 与 HITL resume 的真实 API。
2. **阶段 1｜基线升级与 SSE 收口**：升级 Boot/Spring AI/Spring Cloud 基线并跑全量单测与 `e2e-smoke.ps1`；完成 `agentscope-thinking-display` 收口归档，保留其契约测试作为回归基线。
3. **阶段 2｜Graph 工作流**：新增 `echannel-agent-graph`，落地四阶段流程、MCP 工具绑定、checkpoint 与 HITL 中断/恢复；在 `rdmp` 侧提供受控 MCP 工具面；以真实需求数据完成「提交→分析→意见→落库」闭环与重复恢复幂等验证。
4. **阶段 3｜抽出独立 AgentScope 服务**：新增 `echannel-agent-runtime`，迁移运行时与工具/记忆/守门链路；共享 `SessionStore` 与 `ConversationHistoryStore`；先以同进程等价测试核对 `/api/v1/chat` 与 `/chat/stream` 结果一致。
5. **阶段 4｜A2A / AG-UI 切换**：`app` 与 `graph` 经 A2A 调用 `agentscope-runtime`；前端切到 AG-UI 事件流与中断恢复；网关增加对应路由与限流口径；扩展 `demo-up.ps1` 到五进程。
6. **阶段 5｜收口**：全量单测、`e2e-smoke.ps1`、`smoke-rdmp.sh`、浏览器手工路径与 `openspec validate --strict`；更新 `README.md`、`docs/ARCHITECTURE.md`。
7. **回滚**：前端开关切回同步 `/chat`，网关 `/api/agent/**` 路由指回 `app :8081` 内嵌运行时（阶段 3 保留临时开关至阶段 5 验收后移除）；Graph 服务独立启停，不影响问答主链。

## Open Questions

- A2A gRPC 绑定是否纳入首期（取决于内网是否有 gRPC 入口与压测需求；不影响 HTTP+JSON/JSON-RPC 主链路）。
- Graph checkpoint 最终选用 Redis 还是 MySQL，取决于部署环境现有实例容量；接口抽象保持不变，不影响阶段划分。

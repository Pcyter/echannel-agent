# Tasks

## 1. 依赖与协议基线 spike

- [x] 1.1 验证 Spring Boot 4.2.x / Spring AI 2.1.x / Spring Cloud 对表版本与 `spring-ai-agent:0.8.1`（`spring-ai-agent-a2a-server-autoconfigure`、`-jsonrpc`、`-httpjson`、`-client`）、`spring-ai-alibaba-graph-core`、AgentScope 2.0 A2A/AG-UI 扩展在内网私服 `echannel_virtual` 的解析与 JDK 21 兼容性；验证：`mvn -o dependency:resolve` 成功或记录私服缺口与中央仓验证结论，写入 `design.md` 依赖清单
- [x] 1.2 跑通最小协议 spike：A2A 1.0 AgentCard（`/.well-known/agent-card.json`）、`SendMessage`/`GetTask` 与 HTTP+JSON/JSON-RPC 绑定，Graph `StateGraph` 的 `interrupt`/`resume` + checkpoint，AG-UI SSE 事件帧与 `resume[]`；验证：spike 用例可复现协议版本 `1.0` 调用不出现 404 / `-32601`，事件与恢复断言通过
  - 实测：改用零第三方依赖标准协议层（`A2aProtocol`/`HttpJsonRpcA2aClient`/`AguiProtocol`，见 `design.md` 实施偏差记录）；五进程真实 HTTP 下双端 AgentCard 200 且 `protocolVersion=1.0`，`SendMessage`/`GetTask`、Graph HITL、经网关 AG-UI 19 帧全通过
- [x] 1.3 升级父 pom 基线到 Spring Boot 4.2.1 + Spring AI 2.1.1 + Spring Cloud 2026.0.1，并引入 `spring-ai-alibaba-graph-core:2.1.0.1` 与 AgentScope A2A/AG-UI starter（2.0.5，同现有 core 版本）；验证：`mvn clean test` 全绿，既有 35 类用例无删减，Jackson 2/3 并存由 `JacksonCoexistenceTest` 兜底
  - 实测：Boot 4.0.8→4.2.1、Cloud 2025.1.3→2026.0.1（Gateway 5.0.x→5.1.1）、Jackson 2.21.5→2.21.8；`mvn clean test` **BUILD SUCCESS**，8 模块全绿、**37 类 / 185 例 / 0 失败**；项目既有模块未引用 Spring AI，基线升级未触及业务代码。私服制品 GET 正常（仅 metadata 接口 502），Boot 4.2.1 与 Gateway 5.1.1 均由私服成功下载。

## 2. 收口流式变更并建立回归基线

- [x] 2.1 完成 `agentscope-thinking-display` 剩余 4.2/4.3/5.x：补 `npm run build`、勾选 tasks、`README.md` 接口表与 `manual-checklist.md` 手工路径；验证：`npm run typecheck && npm run build` 通过，`openspec validate agentscope-thinking-display --strict` 通过
  - 实测：该变更已由用户完成并归档（commit `dc02ffb`，归档目录 `2026-12-24-agentscope-thinking-display`，12/12 任务勾选）；`README.md` 已含 `/api/v1/chat/stream` 接口表与「思考过程展示（SSE）」章节，`slim-code-30/manual-checklist.md` 已含第 7 节「思考过程展开 → 自动收起 → 手动回看 → 中断回退」；本次复核 `npm run build` 通过（js 1,087.84 kB / gzip 356.55 kB）、`openspec validate --all --strict` 12 项全过（含归档后的 `chat-thinking-progress` 规格）
- [x] 2.2 固化迁移前行为基线：记录 `/api/v1/chat` 与 `/api/v1/chat/stream` 在普通问答、工具执行、澄清、未授权、降级五类场景的响应与 `steps` 契约；验证：`mvn -o clean test` 与 `scripts/e2e-smoke.ps1` 全通过，基线结果落 `openspec/changes/graph-agentscope-a2a-split/baseline.md`
  - 实测：`baseline.md` 已落盘（接口与传输、五类场景契约、记忆与守门、**4 项迁移前已知偏差**、回归对照口径）；`mvn clean test` BUILD SUCCESS（37 类 / 185 例 / 0 失败）；`java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=local --server.port=8083` + `AGENT_BASE=http://localhost:8083 scripts/e2e-smoke.ps1` **smoke passed**（7 段全通过：health、summary、tools、手机号脱敏 `138****5678`、L2 拦截、审批往返、下线端点 404）

## 3. Spring AI Alibaba Graph 需求审批工作流

- [x] 3.1 新增 `echannel-agent-graph` 模块与父 pom 依赖管理，落地 `submit → analyze → approval_opinion → persist` 四节点 `StateGraph` 与共享状态定义；验证：`mvn -o -pl echannel-agent-graph -am test` 通过，单测断言节点执行顺序与状态传递
  - 实测：模块已注册进父 pom `<modules>`；四节点 `StateGraph`（`interruptBefore("persist")`）+ `OverAllState` 共享状态（`RequirementWorkflowState` 13 个键 + `ReplaceStrategy`）落地；`mvn -pl echannel-agent-graph -am test` **BUILD SUCCESS，14 例全绿**（`RequirementApprovalGraphTest` 10 + `RequirementWorkflowControllerTest` 4），断言节点触达顺序 `analyze → persist`、状态传递与三态流转
  - 构建口径修正：本机 Maven 实际使用 `E:\dev\apache-maven-3.8.2\Repositories` 作为本地仓库（由 `conf/settings*.xml` 的 `<localRepository>` 指定），且制品 `_remote.repositories` 标记来源为 `alimaven`，需以 `-s conf/settings-ai.xml -llr` 运行离线构建，否则报 `Non-resolvable import POM`
- [x] 3.2 在 `echannel-agent-rdmp` 暴露受控 MCP 工具面（需求查询、审批意见、需求落库），按节点绑定只读/写工具集并沿用 WRITE 默认拒绝；验证：单测覆盖授权工具调用成功与未授权写工具被拒且零写入
  - 实测：rdmp 新增 `mcp` 包（`spring-ai-starter-mcp-server-webmvc:2.1.1` 与 Boot 4.2.1 对表），`@McpTool` 暴露 `rdmp_requirement_search`（只读）、`rdmp_requirement_write_opinion`（写）、`rdmp_requirement_persist`（写，幂等）；`McpToolAuthorization` 校验 `X-User-Id`/`X-Trace-Id` 必填与 `X-Allowed-Tools` 显式授权；`McpPersistIdempotency` 以流程实例标识幂等；Graph 侧 `NodeToolPermissions` 按节点最小化绑定并与 rdmp 形成双层校验。
  - 单测：`RequirementWorkflowToolServiceTest` 7 例（授权读成功、缺身份拒绝、未授权写零写入、授权落库 1 需求 + 1 审批记录、重复落库幂等、工具清单权限声明）+ `NodeToolPermissionsTest` 2 例（默认绑定、落库节点未授权写工具时流程 FAILED 且零写入）全绿；`mvn -pl echannel-agent-rdmp test` 29 例、`mvn -pl echannel-agent-graph test` 16 例全绿
- [x] 3.3 实现 checkpoint 持久化与 HITL 中断/恢复：审批意见生成后、落库前暂停，支持批准、修改意见与驳回，恢复仅执行中断后阶段；验证：单测断言批准/修改/驳回三条路径、重复恢复仅产生一条需求与一条审批记录、服务重启后可从快照恢复
  - 实测：`MemorySaver` / `FileSystemSaver` 双实现（`graph.checkpoint.type=memory|file`，默认 file）；批准/修改/驳回三路径单测全绿，驳回不落库；重复 `decide` 幂等——落库仅 1 次、需求仅 1 条；文件检查点场景下重建 saver + service 后仍可从快照恢复并完成落库
  - 关键修正：`getPendingInterruption` 对 `interruptBefore` **编译期中断**返回空（只覆盖运行期动态中断），早期实现据此误判「无待中断」导致恢复不落库；改用检查点快照 `StateSnapshot.next()` 判定中断态（`next` 非 `__END__`/`__START__` 即待执行），恢复仍走 `updateState` + `invoke(Map.of(), updated.withResume())`
- [x] 3.4 实现流程失败诚实降级与敏感信息边界：MCP 失败、状态损坏与落库失败返回可读中文与追踪标识，checkpoint 不含原始提示词与敏感入参；验证：单测断言不出现异常类名/工具内部标识，且失败时不声称已创建需求
  - 实测：查询失败与落库失败分别降级为 `FAILED` + 可读中文（"需求分析所需的查询暂不可用，请稍后重试" / "需求落库未成功，请稍后重试"），单测断言不含 `IllegalStateException`、不含 `db://` 内部地址；失败时 `requirementId` 为空，不声称已创建需求；checkpoint 仅存 13 个流程状态键（标题/描述/分析/意见等），不存原始提示词、模型原文与工具入参敏感值
- [x] 3.5 补工作流文档：在 `README.md` 与 `docs/ARCHITECTURE.md` 写清 Graph 服务入口、MCP 工具清单、中断点与检查点存储；验证：文档命令与端口与实际配置一致
  - 实测：`README.md` 新增「需求审批 Graph 工作流（:8085）」「A2A / AG-UI 协议分工」并更新五进程演示；`docs/ARCHITECTURE.md` 新增 §9 五进程权威拓扑，逐项核对端口 8080/8081/8082/8084/8085、REST 路径 `/api/v1/workflows/requirements/**`、MCP 三工具、中断点与 `./data/graph-checkpoints`

## 4. 抽出独立 AgentScope 问答服务

- [x] 4.1 新增 `echannel-agent-runtime` 模块，迁移 `AgentScopeDialogueRuntime`、`AgentScopeModelAdapter`、`AuthorizingAgentTool` 与 `ThinkingRecorder` 的运行时实现，保持 `SessionStore`/`ConversationHistoryStore`/`GuardedModelGateway` 同源；验证：`mvn -o -pl echannel-agent-runtime -am test` 通过，既有运行时单测不删减且迁移后断言全绿
  - 实测：运行时实现、`app.dialogue`/`app.rdmp`/`app.session`/`app.conversation` 源码与全部单测原包路径迁入 `echannel-agent-runtime`（:8082），共享 profile 配置移至 `echannel-agent-config`；`mvn clean test` 10 模块 BUILD SUCCESS
- [x] 4.2 从 `echannel-agent-app` 移除内嵌 `ReActAgent` 构建与工具执行职责，保留 `ChatController` 契约与共享编排入口；验证：`mvn -o clean test` 全绿，`ChatControllerTest`、`ChatTurnOrchestratorTest` 既有断言不改即通过
  - 实测：`AgentScopeDialogueRuntime` 与三个 rdmp 工具加 `@ConditionalOnProperty(name="agent.runtime.mode", havingValue="embedded", matchIfMissing=true)`，`A2aAgentRuntime` 在 `a2a` 模式加 `@Primary`；`ChatController` 契约与单测不变，五进程下 `e2e-smoke.ps1` 7 段全通过
- [x] 4.3 核对跨进程记忆与守门边界：独立服务按 `sessionId` 恢复 `DialogueSlots` 与历史，模型调用仍全经 `GuardedModelGateway`，WRITE 默认拒绝不因来自对端服务而放宽；验证：单测覆盖 memory/redis 两种存储恢复、Redis v1 兼容、跨服务未授权写被拒且审计留痕
  - 实测：`RuntimeApplication` 扫描 `com.nxch.agent.core` 与 `model`/`tools`，保证 `GuardedModelGateway` 与 `DefaultGatekeeper` 同源；`DialogueMemoryIntegrationTest`、`RedisSessionStoreTest`（v1 兼容/v2 往返/截断）、`RedisConversationHistoryStoreTest`、`AuthorizingAgentToolTest`、`DefaultGatekeeperTest` 全绿；A2A 侧 `X-Allowed-Tools` 默认拒绝由 `A2aRuntimeEndpointTest` 与真实 HTTP 冒烟验证

## 5. A2A 1.0 服务间互联

- [x] 5.1 在 `echannel-agent-runtime` 与 `echannel-agent-graph` 发布 A2A 1.0 AgentCard 与服务端传输（HTTP+JSON / JSON-RPC），声明技能、能力与端点；验证：`curl` 获取 AgentCard 200 且 `supportedInterfaces` 协议版本为 `1.0`，`SendMessage`/`GetTask` 调用成功
  - 实测：真实 HTTP 下 8082/8085 AgentCard 200、`protocolVersion=1.0`、`supportedInterfaces` 含 JSONRPC 与 HTTP+JSON 绑定；双端 `SendMessage`/`GetTask` 调用均成功
- [x] 5.2 `app` 与 `graph` 接入 A2A 客户端（封装在统一适配接口后，便于日后替换为 `spring-ai-agent` 实现），透传 `X-User-Id`/`X-Trace-Id`/`X-Task-Id` 与授权上下文；验证：单测/契约测试断言任务状态查询、长耗时不因单次请求超时丢结果、审计记录保留同一用户与追踪标识
  - 实测：`A2aClient`/`HttpJsonRpcA2aClient` + `A2aClientConfig` + `A2aAgentRuntime`；`A2aAgentRuntimeWireTest` 用本地 HTTP 服务端断言纯 JSON-RPC 2.0 报文与 UTF-8 中文正文，修复了 `DialogueExchange` 不可序列化与 `status.message.parts[]` 解析两处真实缺陷；`A2aTaskStore` 支持 `GetTask` 轮询不丢结果
- [x] 5.3 实现跨进程 A2A HITL 中断与恢复，调用方携带人工决策恢复同一任务且不重跑已完成阶段；验证：契约测试覆盖批准恢复、驳回终止与对端不可达时的可读降级，不污染本地流程状态
  - 实测：`A2aGraphEndpointTest` + 真实 HTTP：`submit` → `input-required/AWAITING_APPROVAL` → `REJECT` `completed/REJECTED`，以及未授权 `APPROVE` 报 `-32002`、显式 `X-Allowed-Tools: rdmp_requirement_persist` 后 `completed/PERSISTED` 且产出 `requirementId`
- [x] 5.4 验证传输版本与错误口径：未声明绑定或不支持版本返回明确错误；验证：集成测试断言无静默 404 / `-32601`，错误含追踪标识且不含内部异常类名
  - 实测：双端单测覆盖不支持版本、未知方法、缺身份与内部错误，返回明确 JSON-RPC 错误码与 `traceId`，不含异常类名；真实 HTTP 未授权审批返回 `-32002` + 可读中文

## 6. AG-UI 前端事件流与中断恢复

- [x] 6.1 `agentscope-runtime` 暴露 AG-UI 事件流，把 `AgentScope` 事件映射为 `RUN_*`/`TEXT_MESSAGE_*`/`REASONING_MESSAGE_*`/`TOOL_CALL_*`/`CUSTOM` 帧，仅推送面向用户的中文摘要；验证：事件映射单测断言不含原始思维链、系统提示词、工具入参原文与内部工具标识
  - 实测：`AguiEventMapper` + `AguiRuntimeEndpoint` 落地 `POST /agui`（`Cache-Control: no-cache`、`X-Accel-Buffering: no`）；`AguiRuntimeEndpointTest` 4 例覆盖摘要边界、中断 `outcome.interrupts[]`/`resume[]` 与 `REJECT` 零执行；经网关真实 SSE 收到 19 帧直至 `RUN_FINISHED`
- [x] 6.2 前端 `api/http.ts`、`api/client.ts` 增加 AG-UI 帧解析、`threadId`/`runId` 与 `resume[]` 支持；验证：`npm run typecheck` 零告警
  - 实测：新增 `echannel-agent-web/src/api/agui.ts`（`parseAguiFrame`、`extractInterrupt`、`aguiStream`、`newAguiThreadId`），`npm run typecheck` 零告警
- [ ] 6.3 `ChatPanel.vue` 映射思考过程到既有折叠区，保留完成后自动收起、手动回看、历史默认收起与断流回退/手动重试语义；验证：`npm run typecheck && npm run build` 通过，浏览器手工演练「展开→自动收起→回看→中断重试」不出现两条助手回复
  - 已完成代码与构建：`runAguiTurn` 把 `REASONING_MESSAGE_*` 映射到既有 `ThinkingStep` 折叠区，保留断流回退与同 `X-Task-Id` 手动重试；`npm run typecheck && npm run build` 通过
  - 待人工：浏览器手工演练「展开→自动收起→回看→中断重试」（本地演示进程无法在自动化工具调用间常驻，未执行）
- [ ] 6.4 前端 HITL 批准/驳回界面：以 `RUN_FINISHED.outcome.interrupts[]` 呈现待确认动作，用户决策后同 `threadId` 带 `resume[]` 恢复；验证：浏览器演练批准与驳回两条路径，写操作仅执行一次或零次
  - 已完成代码与后端契约：`ChatPanel.vue` 渲染「批准并继续 / 驳回」控件并同 `threadId` 带 `resume[]` 恢复；后端 `AguiRuntimeEndpointTest` 已验证 `REJECT` 零调用运行时
  - 待人工：浏览器批准与驳回两条路径演练

## 7. 网关、启动脚本与部署口径

- [x] 7.1 `echannel-agent-gateway` 增加 `graph :8085` 与 `agentscope-runtime :8082` 的路由与限流口径，保持 `/api/agent/**` 与 `/api/rdmp/**` 既有路径与 `StripPrefix` 不变；验证：`RateLimitFilterTest` 全绿，经网关 `curl -N` 分段收到 AG-UI 事件帧
  - 实测：网关 `application.yml` 新增 `/api/graph/**` 与 `/api/runtime/**`（`StripPrefix=2`），`RateLimitFilter` 限流前缀扩展为三个 Agent 前缀，`RateLimitFilterTest` 全绿；经 `8080/api/runtime/agui` 收到 19 帧（`RUN_STARTED` → `RUN_FINISHED`）
- [x] 7.2 扩展 `scripts/demo-up.ps1` 到五进程（端口占用检查、健康等待、`-Stop` 清理），并加前端切回同步 `/chat` 的回滚开关；验证：`demo-up.ps1 -SkipBuild` 起五进程后各 `/actuator/health` 均 200，`-Stop` 全部退出
  - 实测：修复 runtime 漏扫 `com.nxch.agent.core`（缺 `Gatekeeper`）与 graph `LocalRequirementWorkflowTools` 被 `@ConditionalOnMissingBean` 抑制两处启动阻塞；五端口 8080/8081/8082/8084/8085 `/actuator/health` 全 200，`-Stop` 全部退出，`-Embedded` 回滚开关与 `-WithWeb -Agui` 就绪
- [x] 7.3 同步 `README.md` 模块表、接口表、端口与启动说明，以及 `docs/ARCHITECTURE.md` 的双运行时拓扑；验证：文档中的端口、路由与命令与实际配置逐项一致
  - 实测：README 更新 Boot 4.2.1、模块表、五进程启动、Graph/MCP/HITL 与 A2A/AG-UI 分工；`docs/ARCHITECTURE.md` 新增 §9 权威五进程拓扑（§1–§8 标明为迁移前基线）

## 8. 集成回归与收口

- [x] 8.1 全量单测与契约回归：`mvn -o clean test` 全通过，既有 35 类用例无删减且步骤与规格符合性断言全绿；验证：BUILD SUCCESS
  - 实测：`mvn -s conf/settings-ai.xml -o -llr clean test` 10 模块 BUILD SUCCESS；另补 `A2aAgentRuntimeWireTest` 真实 HTTP 序列化回归
- [x] 8.2 端到端冒烟：`scripts/e2e-smoke.ps1`、`scripts/smoke-rdmp.sh` 全通过，并经真实需求数据跑通「提交→分析→审批意见→人工批准→落库」与中断恢复；验证：两段脚本 PASS、FAIL=0，需求与审批记录各新增一条
  - 实测：五进程下 `e2e-smoke.ps1` **smoke passed**（7 段含手机号脱敏 `138****5678`、L2 拦截、审批往返、下线端点 404）；`smoke-rdmp.sh` **PASS=19 FAIL=0**；A2A Graph 真实 HTTP 走通 `submit → AWAITING_APPROVAL → 未授权 APPROVE(-32002) → 显式授权 APPROVE → PERSISTED(REQ-43c0c4e1-...)` 与 REJECT 路径
- [x] 8.3 规格校验：`openspec validate graph-agentscope-a2a-split --strict` 通过
  - 实测：`Change 'graph-agentscope-a2a-split' is valid`

## Workflow follow-up

- 评审通过后执行 `openspec archive graph-agentscope-a2a-split`，确认新增 `graph-requirement-workflow`、`a2a-agent-interop`、`agui-runtime-streaming` 合入 `openspec/specs/`，且 `agent-dialogue-memory-reasoning` 增量正确应用。

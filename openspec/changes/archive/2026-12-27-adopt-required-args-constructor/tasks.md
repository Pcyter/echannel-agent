# Tasks

## 1. 准备与顺序核对

- [x] 1.1 记录改造前基线：在仓库根执行 `mvn -q -DskipTests compile` 与 `mvn test`，把两个命令的退出码与实际测试统计（总数/失败数）写入 `openspec/changes/adopt-required-args-constructor/verify-baseline.md`，作为后续"行为不变"的对照
- [x] 1.2 逐个确认 36 个目标类的字段声明顺序与既有构造器参数顺序一致；重点人工核对 `AnthropicMessagesGateway`（abstract 基类，字段声明在构造器之后）与 `RequirementCreateTool`（`createdIntents` 为已初始化 final 字段，生成构造器应只剩 `rdmpClient`）；发现不一致的先调整字段顺序，验收标志是该类现有构造器参数列表与字段顺序逐项同名

## 2. core 模块（1 类）

- [x] 2.1 `core/approval/ApprovalRequest` 改为 `@RequiredArgsConstructor`：8 个 final 字段保持原序，`state` 改为字段初始化 `ApprovalState.PENDING`，删掉手写构造器；验收标志是 `mvn -q -pl echannel-agent-core -am -DskipTests compile` 通过，且 `ApprovalService` 的 8 参 `new ApprovalRequest(...)` 无需改动即编译通过

## 3. model 模块（3 类）

- [x] 3.1 `model/DefaultAgentRuntime`、`model/GuardedModelGateway` 改为 `@RequiredArgsConstructor` 并删手写构造器；验收标志是 `mvn -q -pl echannel-agent-model -am -DskipTests compile` 通过，`new GuardedModelGateway(...)`（`ModelGatewayConfig:20`）签名不变
- [x] 3.2 `model/AnthropicMessagesGateway`（abstract，protected 构造器）改用 `@RequiredArgsConstructor(access = AccessLevel.PROTECTED)`；验收标志是同模块编译通过，且 `AgnesRawModelGateway`/`NewlandRawModelGateway` 的 `super(...)` 调用无需改动

## 4. runtime 模块（8 类）

- [x] 4.1 `runtime/rdmp/RequirementApproveTool`、`RequirementCreateTool`、`RequirementQueryTool`、`RequirementRejectTool`、`RequirementReferenceResolver`、`runtime/rdmp/RequirementReviewFlow`、`runtime/agui/AguiRuntimeEndpoint` 改为 `@RequiredArgsConstructor`；验收标志是 `mvn -q -pl echannel-agent-runtime -am -DskipTests compile` 通过，`RequirementReviewFlowTest` 的 5 处构造调用不用改即编译通过
- [x] 4.2 `runtime/conversation/RedisConversationHistoryStore`：删 2 参短构造器，3 参构造器交给 Lombok，`masker` 用 `@NonNull`，`retention` 改为由 `properties` 派生的方法，构造器内的启用日志移到 `@PostConstruct`；验收标志是同模块编译通过，`RedisConversationHistoryStoreTest` 的构造调用补上 `new DefaultMasker()` 后测试通过（`-Dtest=RedisConversationHistoryStoreTest`）

## 5. graph 模块（4 类）

- [x] 5.1 `graph/a2a/A2aRequirementAnalysisDelegator`、`graph/controller/GraphViewerController`、`graph/workflow/GraphViewQuery` 改为 `@RequiredArgsConstructor`；验收标志是 `mvn -q -pl echannel-agent-graph -am -DskipTests compile` 通过
- [x] 5.2 `graph/workflow/ApprovalWorkflowService`：全字段 2 参构造器交给 Lombok，保留 `@Autowired` 的单参默认值构造器；验收标志是同模块编译通过，`GraphViewQueryTest`、`NodeToolPermissionsTest`、`RequirementApprovalGraphTest`、`A2aGraphEndpointTest`、`RequirementWorkflowControllerTest` 里的 2 参构造调用不用改即编译通过

## 6. rdmp 模块（11 类）

- [x] 6.1 `rdmp/controller/CommentController`、`DictController`、`HistoryController`、`RequirementController`、`StatsController`、`rdmp/service/CodeSeqGenerator`、`CommentService`、`DictService`、`StatsService`、`rdmp/mcp/RequirementWorkflowMcpTools` 改为 `@RequiredArgsConstructor`；验收标志是 `mvn -q -pl echannel-agent-rdmp -am -DskipTests compile` 通过；`CommentService`、`DictService` 必须核对 `requirementMapper`/`commentMapper` 这类同类型参数未错位
- [x] 6.2 `rdmp/mcp/RequirementWorkflowToolService`：5 个 final 字段交给 Lombok，构造器里 6 行工具描述 `registry.register(...)` 移到 `@PostConstruct` 方法；验收标志是同模块编译通过，且 `RequirementWorkflowMcpTools` 能拿到同样的工具清单（以现有 MCP 工具相关测试通过为准）

## 7. app 模块（6 类）

- [x] 7.1 `app/a2a/A2aAgentRuntime`、`app/controller/AdminController`、`app/controller/ConversationController` 改为 `@RequiredArgsConstructor`，`AdminController` 去掉已无必要的注入标注；验收标志是 `mvn -q -pl echannel-agent-app -am -DskipTests compile` 通过
- [x] 7.2 `app/controller/ChatController`：删 4 参测试构造器（`ChatController:42` 的 `new ChatTurnOrchestrator(...)`），只保留生成的 1 参构造器并去掉 `@Autowired`；同步改 6 处调用点（`ChatControllerTest:59/92/135/197/221`、`DialogueMemoryIntegrationTest:73`）为先构造编排器再传入；验收标志是 `-Dtest=ChatControllerTest+DialogueMemoryIntegrationTest` 通过
- [x] 7.3 `app/controller/ChatTurnOrchestrator`：删 4 参短构造器，5 参构造器交给 Lombok，`masker` 用 `@NonNull` 去掉 `null → new DefaultMasker()` 回退；同步在 8 处调用点（`ChatTurnOrchestratorTest:81/111/135/163/195/211`、`ChatStreamControllerTest:70`、`DialogueReplayContractTest:148`）补 `new DefaultMasker()`；验收标志是 `-Dtest=ChatTurnOrchestratorTest+ChatStreamControllerTest+DialogueReplayContractTest` 通过
- [x] 7.4 `app/controller/ChatStreamController`：4 参全字段构造器交给 Lombok（`access` 保持包级可见），保留 `@Autowired` 的 2 参生产构造器（虚拟线程执行器与 `SseEmitter` 工厂不是容器 bean，不能由注入决定）；验收标志是同模块编译通过，`ChatStreamControllerTest:74`、`DialogueReplayContractTest:151` 的 4 参调用不用改即编译通过

## 8. gateway 模块（3 类）

- [x] 8.1 `gateway/filter/RouteLogFilter` 改为 `@RequiredArgsConstructor`；验收标志是 `mvn -q -pl echannel-agent-gateway -am -DskipTests compile` 通过
- [x] 8.2 `gateway/filter/RateLimitFilter`：3 参全字段构造器交给 Lombok，保留 `@Autowired` 的 1 参生产构造器；验收标志是同模块编译通过，`RateLimitFilterTest:40`、`RateLimitLogTest:70` 的 3 参调用不用改即编译通过
- [x] 8.3 `gateway/support/GatewayRouteResolver`：生成构造器用 `access = AccessLevel.PRIVATE`，保留 `@Autowired` 的 `GatewayMvcProperties` 构造器与 `of(...)` 静态工厂；验收标志是 `GatewayRouteResolverTest` 通过（`of(...)` 与 `properties` 两条路径都被覆盖）

## 9. 规约与主规格同步

- [x] 9.1 `.claude/skills/dev-standards/SKILL.md` 升 v1.0.7：A2 段新增 A2-6（构造器注入统一 `@RequiredArgsConstructor`；多构造器只保留一个容器注入构造器并显式 `@Autowired`；构造器内禁 `new` 协作者；`@Value` 标量与构造副作用留例外并注明原因），变更日志追加一条并写明来源变更 `adopt-required-args-constructor`；验收标志是版本号、变更日志、A2-6 三处同时存在，且条款编号与正文一致
- [x] 9.2 `openspec/specs/dev-standards/spec.md` 按本次 delta 同步"构造器注入由 Lombok 生成"要求与 5 个场景；验收标志是 `openspec validate adopt-required-args-constructor --strict` 通过（归档阶段再执行正式同步）

## 10. 集成验证

- [x] 10.1 全量回归：仓库根执行 `mvn test`，验收标志是失败数为 0，且与 1.1 记录的基线相比测试总数不减
- [x] 10.2 容器装配验证：`-Dtest=AgentApplicationTests`（含 Spring 上下文启动）通过，验收标志是启动日志里无 "No default constructor found" 与 "expected single matching bean" 类错误
- [x] 10.3 残留检查：主代码里 `@Autowired` 只出现在多构造器的生产构造器上、`grep -rn "new DefaultMasker()" */src/main` 命中数为 0、`grep -rn "this(new ChatTurnOrchestrator" */src/main` 命中数为 0；验收标志是三条检查都符合预期，结果写入 `verify-baseline.md`

## Workflow follow-up

- 改造完成并回归通过后，按项目流程归档本变更（先同步主规格再移动目录）。
- 归档后评估是否另立变更，把 13 个 `@Value` 标量构造器迁到 `@ConfigurationProperties`。

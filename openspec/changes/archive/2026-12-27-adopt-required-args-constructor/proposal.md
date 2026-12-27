# Proposal

## Why

全仓有 36 个类的依赖构造器是手写"逐字段 `this.x = x`"，其中 4 个类还在构造器里直接 `new` 协作者或默认实现（`ChatController:42` 的 `new ChatTurnOrchestrator(...)`、`ChatTurnOrchestrator:57/68` 与 `RedisConversationHistoryStore:59/67` 的 `new DefaultMasker()`、`AuthorizingAgentTool:40/49` 的 `new ToolRunRecorder()`）。依赖关系被藏进构造体，单测专用重载构造器因此长期与生产构造器并存，Spring 只能靠 `@Autowired` 显式指定注入点。

Lombok 已由父 `pom.xml` 统一提供（`lombok.version=1.18.46`、`scope=provided`），规约 A2-1 也写明 `@RequiredArgsConstructor` 全项目可用，但正文至今没有一条"构造器该怎么写"的判据——评审无法判定手写赋值块算不算欠账、构造器里 `new` 协作者算不算缺陷。本次把能替换的构造器一次换干净，并把这个判据写进规约。

## What Changes

- **A 段（29 类，直接替换）**：单构造器且构造体只做 final 字段赋值的类，删手写构造器与 `@Autowired`，改 `@RequiredArgsConstructor`，字段保持 `private final`。含 `ChatController`——删除只服务单测的 4 参构造器（它内部 `new ChatTurnOrchestrator(...)`），6 处调用点改为先构造编排器再注入。
- **B 段（4 类，生成 + 保留生产重载）**：`RateLimitFilter`、`ApprovalWorkflowService`、`ChatStreamController`、`GatewayRouteResolver`。全字段构造器交给 Lombok 生成，生产/默认值构造器保留手写并继续标 `@Autowired`（多构造器必须指定注入点）；`GatewayRouteResolver` 的生成构造器用 `access = AccessLevel.PRIVATE`，对外仍走 `of(...)` 静态工厂。
- **D 段（3 类，生成 + 副作用搬出构造器）**：`ChatTurnOrchestrator`、`RedisConversationHistoryStore` 的 `Masker` 改为必注入（`DefaultMasker` 已是 `@Component`，容器里有 bean），删除 `masker == null ? new DefaultMasker() : masker` 回退与 `new DefaultMasker()` 短构造器；`retention` 改由 `properties` 派生、构造器内的启用日志移到 `@PostConstruct`。`RequirementWorkflowToolService` 的 6 行工具描述注册移到 `@PostConstruct`。
- **C 段（例外，明确不动）**：`@Value` 标量参数（13 类，如 `ApprovalService`、`A2aTaskStore`、`RedisSessionStore`、4 个模型网关）、构造器内净归一化或构建 HTTP 客户端（`HttpJsonRpcA2aClient`、`RdmpClient`、`RdmpRequirementWorkflowTools`、`RequirementApprovalGraph`）、null 回退与泛型强转（`AuthorizingAgentTool`、`AgentScopeModelAdapter`、`DialogueExchange`、`NodeToolPermissions`）、`super(...)` 异常类（10 类）、枚举与委派型（`TransitionAction`、`ChatResponse`、`AgentReply`、`WorkflowView`）、私有构造器工具类。理由逐条写进 `design.md`。
- **规约同步**：`dev-standards` 升 v1.0.7，新增 A2-6（构造器注入统一 `@RequiredArgsConstructor`；多构造器用 `onConstructor_ = {@Autowired}`；`@Value` 标量与构造副作用保留手写构造器并注明原因）。
- 不改 `pom.xml`、不改任何配置项、不改对外 HTTP 契约与图/对话行为。

## Capabilities

### New Capabilities

- 无。

### Modified Capabilities

- `dev-standards`: 新增"构造器注入由 Lombok 生成"的判据与例外清单（A2-6），使评审能判定手写构造器赋值块与构造器内 `new` 协作者是否算缺陷。

## Impact

- 主代码 36 个文件（A 段 29 + B 段 4 + D 段 3），分布在 `echannel-agent-app`、`-core`、`-gateway`、`-graph`、`-model`、`-rdmp`、`-runtime` 七个模块。
- 测试 6 个文件需同步：`ChatControllerTest`（5 处）、`DialogueMemoryIntegrationTest`（1 处）、`ChatTurnOrchestratorTest`（6 处）、`ChatStreamControllerTest`（1 处）、`DialogueReplayContractTest`（1 处）、`RedisConversationHistoryStoreTest`（1 处）。
- 依赖与装配：Bean 装配关系不变，`DefaultMasker` 由容器注入取代构造器内 `new`；`Masker` 由可空参数变为必填参数（容器与测试都需显式提供）。
- 文档：`.claude/skills/dev-standards/SKILL.md`（v1.0.6 → v1.0.7）、`openspec/specs/dev-standards/spec.md`（一条要求）。

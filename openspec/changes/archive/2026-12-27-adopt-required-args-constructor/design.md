# Design

## Context

见 `proposal.md - Why`。当前代码事实（本次逐文件扫描所得，可复核）：

- 主代码（`*/src/main/java`，排除 `target`）共 **36 个类**的依赖构造器是手写逐字段赋值，分布在 app / core / gateway / graph / model / rdmp / runtime 七个模块。
- 构造器形态只有三种：① 单构造器 + 纯赋值（29 类）；② 生产构造器 + 单测重载构造器（`RateLimitFilter`、`ApprovalWorkflowService`、`ChatStreamController`、`ChatController`、`ChatTurnOrchestrator`、`RedisConversationHistoryStore`、`GatewayRouteResolver`、`ApprovalService`、`A2aTaskStore`）；③ 构造器内 `new` 默认实现（`ChatTurnOrchestrator:57/68`、`RedisConversationHistoryStore:59/67`、`AuthorizingAgentTool:40/49`、`ChatController:42`）。
- `DefaultMasker` 已是 `@Component`（`echannel-agent-core/src/main/java/com/nxch/agent/core/guard/DefaultMasker.java`），容器里存在 `Masker` bean，`masker == null ? new DefaultMasker() : masker` 的回退只是为测试构造方便。
- Lombok 由父 `pom.xml` 统一提供（`lombok.version=1.18.46`、`scope=provided`、repackage 已 `excludes`），模块内不写版本。
- 字段声明顺序与既有构造器参数顺序已逐个核对一致（28/29；`AnthropicMessagesGateway` 为 abstract 基类，字段声明在构造器之后，需人工确认）。`RequirementCreateTool` 的 `createdIntents` 是已初始化 final 字段，Lombok 会自动排除，生成的构造器仍是单参 `rdmpClient`，与现构造器一致。

## Goals / Non-Goals

**Goals:**

- 把"构造体只做 final 字段赋值"的 36 个类统一交给 `@RequiredArgsConstructor`，删掉手写赋值块。
- 消除主代码构造器里的 4 处 `new` 协作者/默认实现（3 处改注入，1 处列入例外并注明原因）。
- 给出一条可判定的规约条款（A2-6）与一份例外清单，让评审能给出阻断结论。

**Non-Goals:**

- 不改 `pom.xml`、不改任何 `application*.yml`、不改配置项语义。
- 不把 `@Value` 标量迁到 `@ConfigurationProperties`（另立变更）。
- 不改枚举（`TransitionAction`）、`super(...)` 异常类、委派型 record/工厂（`ChatResponse`、`AgentReply`、`WorkflowView`）、私有构造器工具类的构造器。
- 不改任何对外 HTTP 契约、图节点顺序、对话链路行为与测试断言。

## Decisions

### D1 按"构造体内容"三分法，而不是按是否 Spring 组件

判定规则只有一条：**构造体除 `this.x = x;` 之外没有别的语句（含 `new`、`? :`、日志、注册、强转）**，就替换。

- **A 段（29 类）**：直接删构造器与 `@Autowired`，类上标 `@RequiredArgsConstructor`。
- **B 段（4 类）**：`RateLimitFilter`、`ApprovalWorkflowService`、`ChatStreamController`、`GatewayRouteResolver`——全字段构造器交给 Lombok，窄参数的生产/默认值构造器保留手写。
- **D 段（3 类）**：`ChatTurnOrchestrator`、`RedisConversationHistoryStore`、`RequirementWorkflowToolService`——生成构造器，副作用搬出构造体。
- **C 段（例外）**：其余保持原样。

未按"是否 Spring 组件"划分的理由：非 Spring 类（`GuardedModelGateway`、`RequirementReviewFlow`、`ApprovalRequest`）的赋值块同样只是样板，替换零风险；反之 Spring 类里带 `@Value` 或副作用的构造器无法生成，按组件划分会得出错误的"必须改"结论。

### D2 多构造器场景：`@Autowired` 留在窄参数的生产构造器上

生成的全字段构造器若挂 `@Autowired`，容器会尝试按参数类型找 `LongSupplier`、`boolean`、`Executor`、`Function<Long, SseEmitter>` 这类非 bean，启动即失败。因此 B 段的做法是：

```java
@RequiredArgsConstructor
public class RateLimitFilter extends OncePerRequestFilter {
    private final GatewayProps props;
    private final LongSupplier epochSecond;
    private final boolean summaryFlusher;

    @Autowired
    public RateLimitFilter(GatewayProps props) { this(props, () -> System.currentTimeMillis() / 1000L, true); }
}
```

`@Autowired` 语义没变，只是从"手写构造器"移到"保留的那一个生产构造器"；`onConstructor_ = {@Autowired}` 只在本类确有多个构造器且生成的是注入构造器时才用（本次无此类）。

备选：删掉测试重载、全部走单构造器——会把 `LongSupplier` / `boolean` 之类的测试参数外泄成生产签名，否决。

### D3 `Masker` 改为必注入

`DefaultMasker` 是 `@Component`，容器与测试都能提供；回退分支本身就是"构造器内 new 协作者"，正是本次要清掉的东西。因此：

- `ChatTurnOrchestrator`：删 4 参短构造器，5 参构造器由 Lombok 生成，`masker` 用 `@NonNull` 约束；8 处测试调用点补 `new DefaultMasker()`。
- `RedisConversationHistoryStore`：删 2 参短构造器，3 参生成；`retention` 从字段改为由 `properties` 派生的方法（3 处调用点改用 `retention()`），构造器里的启用日志移到 `@PostConstruct`。

备选：保留回退、只删赋值块：省 9 处测试改动，但 `new DefaultMasker()` 仍留在主代码构造器里，与"替代类实例化"的目标冲突，否决。

### D4 `ChatController` 删掉 4 参测试构造器

`this(new ChatTurnOrchestrator(...))`（`ChatController:42`）是主代码里唯一一处"在构造器里 new 一个完整协作者"。删掉它后 `ChatController` 只剩 `orchestrator` 一个 final 字段，`@RequiredArgsConstructor` 生成 1 参构造器，Spring 单构造器自动注入，`@Autowired` 一并去掉。6 处测试调用点改为 `new ChatController(new ChatTurnOrchestrator(runtime, sessionStore, props, history))`。

### D5 `RequirementWorkflowToolService` 的注册块移到 `@PostConstruct`

5 个 final 字段是纯赋值，构造体里另外 6 行是工具描述注册（写 `registry` 这个已初始化 final 字段）。注册只读常量、无外部依赖，移到 `@PostConstruct` 后顺序与语义不变，`registry` 仍可用 `field = new ...` 初始化，不进入生成构造器。

### D6 `GatewayRouteResolver` 生成私有构造器

生产构造器入参是 `GatewayMvcProperties`（不是字段），字段只有 `List<Mapping>`，静态工厂 `of(Map)` 也走私有构造器。做法：`@RequiredArgsConstructor(access = AccessLevel.PRIVATE)` 生成私有一参构造器，保留 `@Autowired public GatewayRouteResolver(GatewayMvcProperties)`。

### D7 `ApprovalRequest` 把 `state` 提为字段默认值

`ApprovalRequest` 8 个 final 字段与构造参数顺序完全一致（id / taskId / traceId / requester / action / risk / createdAt / expireAt），第 9 行 `this.state = ApprovalState.PENDING` 改为字段初始化 `private ApprovalState state = ApprovalState.PENDING;`，生成构造器正好 8 参。`decidedAt` / `decidedBy` / `comment` 保持非 final 不动。

### D8 例外清单（C 段，不动，逐项记原因）

| 类别 | 类 | 原因 |
| --- | --- | --- |
| `@Value` 标量（13） | `ApprovalService`、`DefaultDataClassifier`、`DefaultGatekeeper`、`InMemorySessionStore`、`RedisSessionStore`、`A2aRuntimeEndpoint`、`A2aGraphEndpoint`、`A2aTaskStore`、`ReadConfigSnapshotTool`、`AgnesRawModelGateway`、`DashScopeRawModelGateway`、`NewlandRawModelGateway`、`OllamaRawModelGateway` | Lombok 生成的构造参数无法承载 `@Value`（`onConstructor_` 只能整体挂注解，不能按参数挂） |
| 归一化 / 建客户端 / 图构建（5） | `HttpJsonRpcA2aClient`、`RdmpClient`、`RdmpRequirementWorkflowTools`、`RequirementApprovalGraph`、`NodeToolPermissions` | 构造体含 `endsWith` 归一化、`HttpClient`/`RestClient` 构建、`Map.copyOf`、状态图装配 |
| null 回退 / 泛型强转（4） | `AuthorizingAgentTool`、`AgentScopeModelAdapter`、`DialogueExchange`、`GatewayRouteResolver`（生产构造器） | 生成构造器表达不了 `x == null ? default : x` 与 `(AgentTool<Object,Object>)` 强转 |
| `super(...)` 异常（10） | `ToolException`、`ToolNotAllowedException`、`ToolNotAuthorizedException`、`BizException`、`A2aTransportException`、`A2aDelegationException`、`ModelInvocationException`、`ModelOutputIncompleteException`、`ModelAccessDeniedException`、`ConversationNotFoundException`、`RdmpUnavailableException` | 需按父类构造器传参，Lombok 不生成 `super` 调用 |
| 枚举 / 委派 / 私有工具类 | `TransitionAction`、`ChatResponse`、`AgentReply`、`WorkflowView`、19 个私有构造工具类 | 与依赖注入无关，替换收益为零 |

### D9 顺序校验作为独立检查项

生成构造器的参数顺序 = 字段声明顺序，与手写构造器的参数顺序不一定相同。改造时必须先比对，不一致先调字段顺序；同类型相邻参数（如 `CommentService` 的 `requirementMapper` 与 `commentMapper`）错位不会编译报错，只会静默注入错对象。本次核对结果见 Context，`AnthropicMessagesGateway` 需人工确认。

## Risks / Trade-offs

- **测试面同步** → 6 个测试文件、15 处调用点要改（`ChatControllerTest` 5、`DialogueMemoryIntegrationTest` 1、`ChatTurnOrchestratorTest` 6、`ChatStreamControllerTest` 1、`DialogueReplayContractTest` 1、`RedisConversationHistoryStoreTest` 1）。`AuthorizingAgentToolTest` 的 4 处短构造器调用不动，因为该类列在例外清单。缓解：改造与测试改动同一提交，跑 `mvn test` 兜底。
- **生成构造器默认 public** → 原本包级可见的构造器（如 `ChatStreamController` 的 4 参、`A2aTaskStore` 无参）会放宽可见性。缓解：需要的类用 `access = AccessLevel.PACKAGE` / `PRIVATE`。
- **Lombok 注解处理在 IDE 与 Maven 下不一致** → 缓解：验证以 `mvn -q -DskipTests compile` 与 `mvn test` 为准，不以 IDE 高亮判定。
- **`@Autowired` 处理不当导致启动失败** → 缓解：B 段每个类只保留一个容器注入构造器；集成测试（`AgentApplicationTests` 等）覆盖容器启动。
- **回退语义变化** → `Masker` 由可空变必填，若有生产装配点没给 `Masker`，容器启动会失败而不是退化。缓解：`DefaultMasker` 是 `@Component`，装配点全部由容器提供；测试显式传 `new DefaultMasker()`。

## Migration Plan

按模块由内向外推进：`core` → `model` → `runtime` → `graph` → `rdmp` → `app` → `gateway`，每个模块 `mvn -q -pl <module> -am -DskipTests compile` 通过后再进下一个；全量 `mvn test` 通过后一次提交。回滚按模块 revert，模块间无交叉依赖（`core` 的 `ApprovalRequest` 是唯一被其它模块直接构造的 A 段类，签名不变）。

## Open Questions

- 是否把 13 个 `@Value` 标量构造器迁到 `@ConfigurationProperties`，留给后续独立变更评估；本次不涉及，不影响规格与任务拆分。

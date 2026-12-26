# Design

## Context

动机见 `proposal.md - Why`，行为契约见 `specs/ops-observability/spec.md` 与 `specs/gateway-rate-limit/spec.md`。以下现状约束决定实现方式（均为实测）：

- **网关是 Servlet MVC**：`spring-cloud-starter-gateway-server-webmvc:5.1.1`，路由表在 `application.yml` 的 `spring.cloud.gateway.server.webmvc.routes`（4 条：`rdmp`→8084、`agent`→8081、`graph`→8085、`runtime`→8082，均用 `Path=` 谓词 + `StripPrefix=2`）。配置由 `GatewayMvcProperties.getRoutesMap()`（`RouteProperties{id,uri,predicates}`）承载，`PredicateProperties{name,args}` 里 `args` 即 `Path` 的 pattern。
- **网关 5 个类零 logger**：`TraceHeaderFilter`（`HIGHEST_PRECEDENCE`，生成/透传 `X-Trace-Id` 并写 MDC）、`RateLimitFilter`（`+1`，令牌桶，拒绝时直接写 429 信封 `code=4290`）。两个过滤器都是 `OncePerRequestFilter`。
- **网关只落控制台**：`gateway` 的 `logback-spring.xml` 只注册 CONSOLE，不 include `config/logback-common.xml`（app/rdmp 才落盘）。`%mask` 脱敏只作用于 INFO 及以上。
- **`add-comments-and-logging` 的 gateway 批次从未落地**：该变更已归档，但批次 2（`tasks.md` 2.1–2.5 起的全部条目）均为未勾选。其 `design.md` 的 D2（事件名 + `key=value`、消息内不重复 `traceId`）、D4（日志参数只传不会抛的标量）、D5（INFO 不打个人信息原文）仍是本项目日志口径，本设计沿用。
- **`@Slf4j` 已具备条件**：父 pom 统一提供 Lombok `1.18.46`/`provided`，`spring-boot-maven-plugin` 已 `excludes`，全仓零 `@Slf4j` 引用。
- **26 处 `LoggerFactory` 的真实构成**：24 处主代码（23 处 `LoggerFactory.getLogger(本类.class)` + `Slf4jAuditLogger` 的命名 logger `AUDIT`）、2 处测试（`RequirementLogTest`、`ErrorMappingTest`，都要 `ch.qos.logback.classic.Logger` 具体类型来挂 `ListAppender` / 调级别）。逐文件核过：`org.slf4j.Logger` 的导入只为该字段服务，没有方法签名依赖它。

## Goals / Non-Goals

**Goals**

- 任意一次经网关的请求，都能只凭日志回答三件事：走的哪条 route、打到哪个上游、结果与耗时。
- 任意一次 429，都能定位到规则、路径与来源，且 traceId 能与响应体对上。
- 全仓日志声明只剩 `@Slf4j` 一种写法，例外只有 3 处且写进规约。

**Non-Goals**

- 不接日志聚合（ELK/Loki）、不加 Micrometer 指标、不暴露新的 actuator 端点。
- 不改 logback pattern、不给 gateway 新增 FILE appender（保持"网关只控制台"的现有部署形态）。
- 不改限流行为：桶容量/补充速率/前缀范围/429 信封字段一律不动（本次只按代码事实修规格文字）。
- 不打印请求/响应正文、不打印 `Authorization` 与提示词；不在网关做鉴权。
- 不动 AUDIT 审计通道的字段与级别，不把 2 处测试日志改造成 `@Slf4j`。
- **不借"Lombok 全量启用"改写存量代码**：`entity/*`、`*Dtos`、`record` 一律不动，本次只在 23 个类上真的用到 `@Slf4j`；也不动任何 `pom.xml`。

## Decisions

### D1 路由日志落在 Servlet 过滤器，不用 SCG 的路由级过滤器

新增 `RouteLogFilter`（`OncePerRequestFilter`，`@Order(HIGHEST_PRECEDENCE + 2)`），在 `chain.doFilter` 前后计时与取状态。

- 理由：`/api/**` 未命中路由时请求根本不进任何 route 的过滤器链（`HandlerFilterFunction` 只在匹配上的路由里跑），路由未命中的场景在 route 级过滤器里**永远看不到**；而 Servlet 过滤器能看到全部进出请求。
- 备选：在 yml 每条 route 的 `filters:` 里加 `BeforeFilterFunctions`/自定义 filter → 否决：4 条路由都要重复配置、无法覆盖 miss、且把可观测性写进业务路由表。
- 备选：`GatewayMvcProperties` + 自定义 `HandlerFunction` → 否决：等于自己维护一份路由表，与 D2 想消除的"两份真相"相反。

### D2 路由身份从 yml 的配置 Bean 反查，不另存映射表

新增 `GatewayRouteResolver`：读 `GatewayMvcProperties.getRoutesMap()`，对每条 route 取 `Path` 谓词的 pattern，按前缀最长匹配出 `RouteMatch(routeId, upstreamUri)`；匹配不到返回 `null`（由 D3 判为 miss）。`path` 只按原始 URI（含网关前缀、未 Strip 前）匹配，与实际转发前的判断一致。

- 理由：yml 是唯一真相。`gateway-rate-limit` 规格那次"只写 agent、代码拦三前缀"的漂移，正是同一映射被抄了两份的结果。
- 兼容：当前 4 条 route 全用 `Path=`；若将来某条改用 Host/Header 等谓词，解析器返回 `route=unknown upstream=unknown` 并照常打日志，不抛异常、不影响转发。
- 测试：`GatewayRouteResolver` 提供以 `Map<String,RouteMatch>` 构造的包内可见工厂，单测不依赖 Spring 上下文（与现有 `RateLimitFilterTest` 直接 `new` 过滤器的风格一致）。

### D3 过滤器顺序：Trace → Limit → RouteLog

```
TraceHeaderFilter  HIGHEST_PRECEDENCE     生成/透传 traceId，写 MDC，回写响应头
RateLimitFilter    HIGHEST_PRECEDENCE + 1 取不到令牌 → 写 429 并 return（不进下一层）
RouteLogFilter     HIGHEST_PRECEDENCE + 2 计时、放行、按状态打一条 gateway.route
```

- 顺序即契约：被拒请求在第 2 层就返回，第 3 层根本没进 → 天然满足"被拒请求不产生转发日志"；两个过滤器都能拿到 MDC 里的 traceId。
- 备选：把路由日志并进 `RateLimitFilter` → 否决：限流只覆盖三前缀，rdmp 与 miss 都没有日志，且两条职责会互相污染。

### D4 级别按响应状态映射

`<400` → `INFO`；`4xx` → `WARN`；`5xx` → `ERROR`；路由未命中（404 且无匹配 route）→ `WARN`。与 `A6-7`（预期内失败 WARN / 系统故障 ERROR）和 `ops-observability` 的级别口径一致。

- 备选：2xx 只打 `DEBUG`（沿用 `add-comments-and-logging` 的 D3）→ 否决：现在网关连一行日志都没有，2xx 也归 DEBUG 等于默认仍然查不到"刚才那次请求走的哪条路由"；本变更的目的就是让默认配置下可见。

### D5 日志格式：事件名 + `key=value`，消息内不重复 traceId

```
gateway.route route=agent upstream=http://localhost:8081 method=POST path=/api/agent/api/v1/chat status=200 costMs=183 stream=false
gateway.route.miss method=GET path=/api/unknown/api/v1/x
gateway.rate-limit.rejected rule=rate-limit key=/api/runtime clientIp=10.1.2.3 method=POST path=/api/runtime/agui status=429 code=4290
gateway.rate-limit.rejected.summary suppressed=30 count=50
```

- `traceId` 由 pattern 的 `[%X{traceId}]` 输出；键顺序固定，便于 `grep 'route=graph'`、`grep 'status=429'` 聚合。
- 参数只传 `String`/int/long/boolean 等不会抛的标量（`design.md` D4 旧口径），不传实体、`List`、`Map`。

### D6 429 用"每条留痕 + 每秒闸门"，不用窗口聚合

每次拒绝先打一条 `gateway.rate-limit.rejected`（带本次 traceId 与 path），同一自然秒内超过 `gateway.rate-limit.log.max-per-second`（缺省 20、`0` 不限）后只累加计数，秒末补一条 `gateway.rate-limit.rejected.summary suppressed=N count=M`。

- 理由：旧设计（`add-comments-and-logging` D3）用 10 秒窗口聚合、只留"最近一次"的 traceId，等于牺牲了单次请求的可追溯性——而能否按 traceId 串起一次请求是 `ops-observability` 的硬要求。闸门把"正常抖动可追溯"和"被刷屏不炸盘"两件事分开处理。
- 实现：`RateLimitFilter` 内一个 `AtomicLong` 记当前秒与计数，秒切换时若 `suppressed>0` 打汇总行；单实例部署，无需分布式。
- 备选：直接每条都打 → 否决：被攻击时等于用日志给自己制造第二个故障。
- 备选：只打聚合不打单条 → 否决：见上，丢 traceId。

### D7 客户端 IP 只取 socket 地址

`request.getRemoteAddr()`，**不解析 `X-Forwarded-For`**（`dev-standards` P3-4：禁信任客户端自报身份）。将来若前置 Nginx/负载均衡，由代理侧把真实来源写进日志，网关不引入这份信任。

### D8 异步/SSE 请求记"首段耗时"，显式标注 `stream`

`chain.doFilter` 返回时，`request.isAsyncStarted()` 为真即 `stream=true`，`costMs` 为"建立上游响应"的耗时，不含流式全程；`status` 取当时已写入的状态码。

- 理由：在网关等流结束需要一个跨线程钩子（`AsyncListener`），会把网关和 SSE 生命周期绑死，且 app/runtime 侧本来就有流结束日志。宁可明确标注"这是首段耗时"，也不假装是总耗时。
- 后果写进 Risks：SSE 中途失败时网关那条日志仍显示 200。

### D9 迁移 `@Slf4j`：只换声明，logger 名不变

`@Slf4j` 生成的字段是 `private static final org.slf4j.Logger log = LoggerFactory.getLogger(当前类.class)`，与手写声明**同名同类型**，因此 logback 的 `logger name` 级别配置（`com.nxch.agent.gateway: INFO` 等）与采集规则全部不受影响。每个文件删掉 `private static final Logger log = ...` 与 `org.slf4j.Logger`/`org.slf4j.LoggerFactory` 导入（已核对：这些导入未被其它成员使用）。

保留 3 处，写进 `A6-4` 例外：

| 文件 | 保留原因 |
| --- | --- |
| `core/guard/Slf4jAuditLogger` | 命名 logger `AUDIT`，按 logger 名路由审计通道，`@Slf4j` 只能生成类名 logger |
| `rdmp/.../RequirementLogTest` | 需 `ch.qos.logback.classic.Logger` 具体类型挂 `ListAppender` 断言 |
| `rdmp/.../ErrorMappingTest` | 需具体类型回调级别验证异常映射 |

- 备选：用 `@Slf4j(topic="AUDIT")` 取代命名 logger → 技术可行但会把审计通道的 logger 名与类绑定，`AUDIT` 是跨类契约，改类名即断采集；否决。
- 备选：测试里 `(Logger) LoggerFactory.getLogger(...)` 改成从 Spring 上下文取 → 增加测试对上下文的依赖，无收益。

### D10 规约只改措辞与例外清单，不新增条款

`A6-4` 改为"存量已清零、禁新增手写声明；命名 logger 与需要 logback 具体类型的测试为例外"，版本升 `v1.0.6` 并追加变更日志。按 `dev-standards` 的边界要求，本条只写"怎么写"，打点范围仍指向 `ops-observability`。

### D12 Lombok 改为"全项目全注解启用"，只在文档侧收敛

依赖侧已就绪，不需要任何 pom 改动：父 `pom.xml` 的 `<dependencies>` 声明 `lombok`（`1.18.46`/`provided`）并被 9 个模块继承，`repackage` 已 `excludes`。所以"全部启用"要改的是**规约措辞**，不是依赖：

- `A2-1` 现写"`record` 与 Lombok 分工"（暗示按场景选择）→ 改为"Lombok 注解全项目可用、不限使用场景"，并把 `record` 从"分工的另一半"降为"不可变契约优先 `record`"的偏好，不再是硬分工。
- `A2-2` 现有三条硬约束**全部保留**，措辞改为"全量启用下仍需守的仅这三条"——它们不是"允许 Lombok 的前提"，而是等价性/序列化的安全线：`@Data` 在继承类上生成的 `equals`/`hashCode` 不含父类字段、`@Builder` 与无参构造混用会把字段默认值置空、可序列化类缺 `serialVersionUID` 会让 RPC/Redis 跨版本反序列化失败。这三点与"启用范围"无关，删掉就是引入真实缺陷。
- `P8` 的 4 条强制里有 3 条与 `A2-2`① ②、`B6` 逐字重复（`callSuper=true`、继承类禁 `@Data`、只用 Jackson）→ 改为指向 `A2-2`/`B6`，`P8` 只留"日期字段 ISO-8601"。理由与 `unify-slf4j-standards` 同源：同一约束写两遍，迟早出现两套强度。
- 变更日志只记一条（Lombok 全量启用 + A6-4 存量清零），版本一次升到 `v1.0.6`。

- 备选：把三条硬约束一并放开（真正的"全注解无限制"）→ 否决：`@Data` 继承与 `serialVersionUID` 缺失是运行时缺陷来源，不是风格问题；"启用"与"正确性底线"是两件事。
- 备选：只改 `A2-1`/`A2-2`、不动 `P8` → 否决：会留下三处同义条款，正是本项目刚用 `unify-slf4j-standards` 清掉的那类问题。
- 备选：顺手把各模块 pom 的 lombok 声明统一（清掉 `rdmp` 的重复声明）→ 不在本次做：依赖改动属 `P6-3` 人工确认范围，且行为等价，留作独立小变更。

### D11 网关不新增落盘 appender

保持 gateway `logback-spring.xml` 现状（仅 CONSOLE）。新增的日志走容器 stdout，由部署侧采集；本次不改日志基础设施，避免把"网关要不要落盘"这个部署决策夹带进来。

## Risks / Trade-offs

- **SSE 中途失败时网关日志仍显示 200**（D8）→ 缓解：`stream=true` 明确标注"首段"，且流内失败由 app/runtime 侧日志覆盖；不把网关日志当作流结果的唯一证据。
- **路由解析耦合 Spring Cloud 的配置类**（`GatewayMvcProperties`/`PredicateProperties` 非本项目 API，升级 5.x 可能变动）→ 缓解：解析逻辑只存在于 `GatewayRouteResolver` 一层，单测用假数据；升级后编译报错会直接暴露，届时只改这一处。
- **网关日志只在控制台**（D11）→ 缓解：本变更先在文档里写清"路由日志在容器 stdout"；若生产无 stdout 采集，路由日志会随容器重建丢失——需要落盘时另开变更加 FILE appender。
- **429 闸门让"部分拒绝"没有单次记录**（D6）→ 缓解：汇总行带 `suppressed` 与 `count`，正常速率下每条都有；排障需要全量时把上限调大或置 0（短时开启）。
- **一秒边界抖动**：跨秒的两次拒绝各自计数，汇总行可能偏多一两行 → 可接受，契约只约束"单秒不超上限"。
- **迁移触碰 23 个文件**（跨 6 个模块）→ 缓解：纯声明替换、零行为变化，逐模块 `mvn -o -q -pl <module> test` 验证；终态用 `grep -r LoggerFactory --include=*.java` 只剩 3 处作为机器可判的验收。
- **规格标题与内容不一致**：`gateway-rate-limit` 中"限流仅作用于 Agent 路由"这个标题保留原文（delta 合并按标题匹配），内容改为三前缀 → 缓解：`design.md` 记明留待专门的重命名变更；不在本变更里做 rename + modify 两步合并，避免归档时丢内容。

## Migration Plan

无数据迁移；`gateway.rate-limit.log.max-per-second` 为可选键，不配置等价于"缺省 20"，不改变限流行为。

```
批 1  gateway 日志：GatewayRouteResolver + RouteLogFilter + RateLimitFilter 打点 + 配置键 + 单测
批 2  规格与实现对齐：gateway-rate-limit 主规格三前缀（归档时同步，本变更内不改代码行为）
批 3  @Slf4j 迁移：core/model/app → rdmp → graph/runtime（逐模块编译+测试）
批 4  口径收尾：A2-1/A2-2 改为全量启用、P8 去重、A6-4 存量清零、升 v1.0.6；全仓 grep 验收
```

回滚：每批一个 commit，`git revert` 即可；批 3 与批 1 无耦合，可单独回滚（回滚后功能不变，只是回到两种写法并存）。

## Open Questions

- 闸门缺省 20 条/秒是拍的初始值，真实拒绝率要看一周日志再定；只影响配置默认值，不动契约与任务拆分。
- 网关日志是否落盘、是否接集中采集，属于后续独立变更（本变更明确不做）。

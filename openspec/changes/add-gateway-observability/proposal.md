# Proposal: 网关限流 / 路由日志补齐 + LoggerFactory 全量迁 @Slf4j

## Why

网关是整条链路唯一"什么都看得见"的位置，现在却是唯一"什么都不记"的位置。实测：`echannel-agent-gateway` 5 个 Java 类**零 `Logger`**——`RateLimitFilter` 判完令牌直接写 429 业务信封（`code=4290`）就 return，`TraceHeaderFilter` 生成/透传完 `X-Trace-Id` 也只写 MDC，两个过滤器一句日志都不留。

后果是三类问题都查不动：

- 用户反馈"刚才页面报错/转圈"，网关侧只有一条 429 或一个 404，没有 route、没有状态码、没有耗时，只能逐个去打 8081/8084/8085/8082 的日志赌运气；
- 限流一旦误伤（Agent/Graph/Runtime 共用一个进程内令牌桶），没人知道是谁、哪个路径在超速，`ops-observability` 规格里"限流拦截留下日志"这条 Scenario 至今没有实现；
- 路由写错或前缀未配置（如 `/api/xxx/**` 没有对应 route）时，网关静静返回 404，没有任何"路由未命中"信号。

另一条线是日志声明口径：`dev-standards` A6-4 已把 `@Slf4j` 定为【强制】，但存量 26 处 `LoggerFactory.getLogger(...)` 当初按"改到才迁"过渡，实际一直没迁——同一份代码里两种写法并存，评审无法判定，新人照抄哪一版都对。

## What Changes

- **网关补路由转发日志**：每个经网关转发的请求产生**一条** `gateway.route` 记录，含 `route`（yml 路由 id）、`upstream`（目标地址）、`method`、`path`、`status`、`costMs`；2xx/3xx 走 `INFO`，4xx 走 `WARN`，5xx 走 `ERROR`；`/actuator/**`、静态资源、CORS 预检、非 `/api/**` 不计。
- **网关补路由未命中日志**：`/api/**` 请求未匹配任何 route（响应 404 且无 route 命中）时打一条 `WARN gateway.route.miss path=...`，让"路由配漏"不再静默。
- **网关补限流拒绝日志**：每次 429 打一条 `WARN gateway.rate-limit.rejected`，含规则名、限流键（route 前缀 + 客户端 IP）、`path`、`status=429`、`code=4290`；`traceId` 由 pattern 携带。为避免被刷爆磁盘，加一层**每秒闸门**：超过 `gateway.rate-limit.log.max-per-second`（缺省 20）后本秒剩余拒绝只计数，下一秒补一条 `gateway.rate-limit.rejected.summary` 汇总被抑制条数。
- **顺带同步一处规格与实现的已知偏差**：`gateway-rate-limit` 主规格写"仅约束 `/api/agent/**`"，实现（`RateLimitFilter.LIMITED_PREFIXES`）与单测（`graphAndRuntimePathsAreLimitedToo`）都是 agent/graph/runtime 三前缀。本次按代码事实修规格，**不改限流行为**，让拒绝日志里的"命中规则"有确定含义。
- **26 处 `LoggerFactory` 收敛**：23 个类的 `private static final Logger log = LoggerFactory.getLogger(X.class)` 改为 `@Slf4j`（logger 名随类名，不变），删掉对应 `org.slf4j.Logger`/`LoggerFactory` 导入；剩余 3 处**保留并写入例外**：`Slf4jAuditLogger` 用命名 logger `AUDIT`（审计通道，`@Slf4j` 只能给类名 logger）、`RequirementLogTest` / `ErrorMappingTest` 需要 `ch.qos.logback.classic.Logger` 具体类型来挂 `ListAppender` 或调级别。
- **口径同步：日志声明**：`.claude/skills/dev-standards/SKILL.md` 的 `A6-4` 由"存量 26 处不单开改写任务、改到才迁"改为"存量清零 + 3 处例外"。
- **口径同步：Lombok 全项目全注解启用**：`A2-1` 由"`record` 与 Lombok 分工"改为"Lombok 注解全项目可用、不限使用场景（不可变契约仍优先 `record`，但不再是硬分工）"，`A2-2` 明确"全量启用下仍需守的仅三条"；`P8` 里与 `A2-2`① ②、`B6` 重复的 3 条强制改为指向，`P8` 只留日期序列化一条。同一次升版 v1.0.6、同一条变更日志。
- **事实记录（不改 pom）**：Lombok 已由父 `pom.xml` 的 `<dependencies>`（`1.18.46`/`provided`）被 9 个模块继承，任何模块都可直接用注解；`echannel-agent-rdmp/pom.xml:65-68` 额外重复声明一次（不写版本/作用域，继承 provided），行为等价，本次不动，仅在变更日志里记明现状，避免后来者以为只有 rdmp 能用。

## Capabilities

### New Capabilities

无。网关日志属于运行期可观测性，归 `ops-observability` 已有的"关键业务节点必须留痕"之下，不另开能力，避免与其节点清单重复定义。

### Modified Capabilities

- `ops-observability`：把"网关限流拦截""网关路由转发"两个节点从一句概括落成可判定的字段契约——路由日志一请求一条及级别口径、路由未命中留痕、限流拒绝可追溯且带刷屏闸门。
- `gateway-rate-limit`：限流作用范围由"仅 `/api/agent/**`"修正为 `agent`/`graph`/`runtime` 三前缀（与代码、单测一致），并明确拒绝日志中"命中规则"的取值。

## Impact

- **代码**：`echannel-agent-gateway`（新增 `filter/RouteLogFilter`、`support/GatewayRouteResolver`，改 `filter/RateLimitFilter`、`config/GatewayProps`、`application.yml`）；`core`/`model`/`app`/`rdmp`/`graph`/`runtime` 共 23 个类的日志声明。
- **接口契约**：无新增/修改端点，429 响应体与状态码不变（日志为旁路），`X-Trace-Id` 行为不变。
- **配置**：新增一个可选键 `gateway.rate-limit.log.max-per-second`（缺省 20，`0` 表示不限）；不写该键时与现有行为一致，仅多出日志。
- **依赖**：无新增。Lombok 已由父 pom 统一提供（1.18.46/provided，`repackage` 已 exclude），`@Slf4j` 不引入运行时依赖。
- **日志量**：路由日志 1 行/请求；限流拒绝按闸门封顶 20 行/秒 + 每秒 1 行汇总。网关当前只有 CONSOLE appender（`logback-spring.xml` 未落盘），日志进容器 stdout，需由采集侧承接——见 `design.md` 的取舍说明。
- **文档**：`dev-standards` 升 v1.0.6（`A2-1`/`A2-2` 改为全量启用、`P8` 去重、`A6-4` 存量清零，一条变更日志）；`gateway-rate-limit`、`ops-observability` 主规格待归档时同步。

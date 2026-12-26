# Tasks

## 1. 路由转发日志（`ops-observability`：路由转发逐请求留痕 / 路由未命中须留痕）

- [x] 1.1 新增 `echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/support/GatewayRouteResolver`：注入 `GatewayMvcProperties`，对每条 route 取 `Path` 谓词（`PredicateProperties.args` 的取值，按 `,` 拆多 pattern；注意 yml 短写绑成 `_genkey_0` 这类键），按最长前缀匹配返回 `RouteMatch(routeId, upstreamUri)`，不命中返回 `null`；另提供以 `Map<String,RouteMatch>` 构造的包内可见工厂供单测。验证：`GatewayRouteResolverTest` 覆盖四条 route 命中、最长前缀优先（`/api/agent/x` 只命中 agent）、未命中返回 null
- [x] 1.2 新增 `filter/RouteLogFilter`（`OncePerRequestFilter`，`@Order(Ordered.HIGHEST_PRECEDENCE + 2)`）：`/api/**` 且非 `OPTIONS` 才纳入；计时包住 `chain.doFilter`；结束按 D5 格式打一条 `gateway.route route=.. upstream=.. method=.. path=.. status=.. costMs=.. stream=..`，级别按 D4（`<400` INFO / 4xx WARN / 5xx ERROR）；`request.isAsyncStarted()` 为真时 `stream=true`。验证：`mvn -o -q -pl echannel-agent-gateway -am test` 全绿
- [x] 1.3 `RouteLogFilter` 补未命中分支：`/api/**` 且 `resolver.resolve()` 为 `null` 时打 `WARN gateway.route.miss method=.. path=..`，不写响应、不改状态码。验证：单测断言 `GET /api/unknown/api/v1/x` 只产生 miss 一行、无 `gateway.route`，且 `MockHttpServletResponse` 状态码与原响应一致
- [x] 1.4 排除项落实：`/actuator/**`、非 `/api/**`、`OPTIONS` 预检不产生任何 `gateway.route`/`gateway.route.miss`。验证：`RouteLogFilterTest` 用 `ListAppender` 断言三类请求后 appender 为空，而 `/api/rdmp/**` 请求恰好一行

## 2. 限流拒绝日志（`ops-observability`：限流拒绝逐次留痕 / 每秒闸门）

- [x] 2.1 `GatewayProps.RateLimit` 增加 `logMaxPerSecond`（缺省 `20`，`0` 表示不限），`application.yml` 的 `gateway.rate-limit` 下补 `log-max-per-second: 20` 与注释；验证：`GatewayProps.defaults()` 与空配置下取到 20，yml 显式写 `0` 时取到 0
- [x] 2.2 `RateLimitFilter.writeRejected` 前补逐次 WARN：`gateway.rate-limit.rejected rule=rate-limit key=<命中前缀> clientIp=<getRemoteAddr> method=.. path=.. status=429 code=4290`；`key` 取 `LIMITED_PREFIXES` 中命中的那一项（日志内容与响应体 traceId 一致，因为同一 MDC）。验证：单测断言拒绝后恰好一条 `gateway.rate-limit.rejected`，含 `key=/api/runtime`、`status=429`、`code=4290`
- [x] 2.3 实现每秒闸门：`AtomicLong` 记"当前秒 + 已打条数 + 被抑制条数"，秒切换时若被抑制数 > 0 打一条 `WARN gateway.rate-limit.rejected.summary suppressed=N count=M`；上限取 2.1 的配置。验证：单测以固定时钟注入同一秒内 50 次拒绝（上限 20），断言 20 条逐次 + 1 条 `suppressed=30`；上限配 0 时断言 50 条逐次、无 summary
- [x] 2.4 被拒请求不得产生转发日志：验证 `RateLimitFilterTest` 增加一条断言——拒绝后 `RouteLogFilter` 的 appender 为空（过滤器顺序由 `@Order` 保证），并在测试注释里写明该断言对应 `ops-observability` 的"被拒请求不产生转发日志"

## 3. 配置与启动自检

- [ ] 3.1 `application.yml` 只新增 2.1 的一个键，其余 diff 为零；`logback-spring.xml` 不变。验证：`git diff --stat` 只含 `application.yml`，且 `gateway` 仍只有 CONSOLE appender
- [ ] 3.2 启动真机自检：`scripts/demo-up.ps1` 起 8080/8081/8084，分别打 `/api/rdmp/**`、`/api/agent/**`、一个未配置前缀、一次超速 `/api/runtime/**`。验证：控制台依次出现 `gateway.route`、`gateway.route`、`gateway.route.miss`、`gateway.rate-limit.rejected`，四条 `traceId` 均与响应头 `X-Trace-Id` 对应，429 响应体 `traceId` 与日志一致
- [ ] 3.3 幂等性：同一批请求连续跑两轮。验证：两轮日志条数一致（除时间戳/耗时外内容一致），无限流误伤、无重复 `gateway.route`

## 4. `@Slf4j` 迁移（23 个类）

- [x] 4.1 `echannel-agent-core` + `echannel-agent-model`：`HttpJsonRpcA2aClient`、`AnthropicMessagesGateway` 加 `@Slf4j`，删手写字段与 `org.slf4j.Logger`/`LoggerFactory` 导入。验证：`mvn -o -q -pl echannel-agent-core,echannel-agent-model -am test` 全绿
- [x] 4.2 `echannel-agent-app`（5 个类）：`StartupInfoPrinter`、`A2aAgentRuntime`、`ChatTurnOrchestrator`、`ChatStreamController`、`controller/GlobalExceptionHandler`。验证：`mvn -o -q -pl echannel-agent-app -am test` 全绿；`StartupInfoPrinter` 启动输出与改前一致（人工对照一次启动日志）
- [x] 4.3 `echannel-agent-rdmp`（5 个类）：`RequirementService`、`DictService`、`CommentService`、`RequirementWorkflowToolService`、`controller/GlobalExceptionHandler`；两个测试类**保持** `LoggerFactory` 并各自加一行注释说明为何不能迁移。验证：`mvn -o -q -pl echannel-agent-rdmp -am test` 全绿，`RequirementLogTest`/`ErrorMappingTest` 仍能挂 `ListAppender` 并断言到日志
- [x] 4.4 `echannel-agent-graph`（6 个类）+ `echannel-agent-runtime`（5 个类）：`GraphWorkflowConfig`、`A2aGraphEndpoint`、`ApprovalWorkflowService`、`RequirementApprovalGraph`、`GraphViewerController`、`LocalRequirementWorkflowTools`、`AguiRuntimeEndpoint`、`A2aRuntimeEndpoint`、`RedisConversationHistoryStore`、`AgentScopeDialogueRuntime`、`AgentScopeModelAdapter`。验证：`mvn -o -q -pl echannel-agent-graph,echannel-agent-runtime -am test` 全绿
- [x] 4.5 例外与终态验收：`Slf4jAuditLogger` 保留命名 logger 并在类注释写明原因（不能 `@Slf4j`：需按 logger 名 `AUDIT` 路由）；全仓 `grep -rn "LoggerFactory" --include=*.java` 实测剩 **5 处声明位**（`Slf4jAuditLogger` 的 `AUDIT` + 4 个测试类：`RequirementLogTest`、`ErrorMappingTest`、`RouteLogFilterTest`、`RateLimitLogTest`——后两个为本次新增，挂 `ListAppender` 同样需要 logback 具体类型），每处均已加注释说明缘由。验证：命令输出全部落在例外清单内；`jar tf` 抽查任一可执行 jar 的 `BOOT-INF/lib` 不含 `lombok`
- [x] 4.6 行为等价抽查：任选 3 个已迁类（含 `RequirementService`、`A2aRuntimeEndpoint`），在 `logging.level.com.nxch.agent.<module>=DEBUG` 与 `INFO` 两档各跑一次。验证：logger 名（日志行 `%logger{36}` 段）与迁前一致，级别过滤行为不变

## 5. 规约口径（`dev-standards`：Lombok 全量启用 + `@Slf4j` 存量清零）

- [x] 5.1 依赖事实核对（**不改任何 `pom.xml`**）：确认 9 个模块都通过父 pom `<dependencies>` 继承到 `lombok 1.18.46/provided`，并记录 `echannel-agent-rdmp/pom.xml:65-68` 的重复声明现状。验证：`mvn -o -q -pl echannel-agent-<各模块> -am dependency:tree -Dincludes=org.projectlombok:lombok` 每个模块都能列出 `provided` 的 lombok；`git status` 无 `pom.xml` 改动
- [x] 5.2 `A2-1` 改写为全量启用：目标文字"Lombok 注解全项目可用、不限使用场景（`@Getter`/`@Setter`/`@Builder`/`@Slf4j`/`@RequiredArgsConstructor` 等；依赖由父 pom 统一提供，1.18.46/provided，模块内不写版本）；不可变契约仍优先 `record`（`controller/ApiResponse`、`*Dtos`），`record` 不因 Lombok 可用而弃用"。验证：正文不再出现"`record` 与 Lombok 分工"这种按场景限定的表述
- [x] 5.3 `A2-2` 措辞改为"全量启用下仍必须守的三条"，三条硬约束**一条不删**（继承类禁 `@Data`、`@EqualsAndHashCode(callSuper=true)`、可序列化类显式 `serialVersionUID`），保留 `@Builder` 与无参构造混用的字段默认值告警与"依赖由父 pom 统一提供/可执行 jar 不含 lombok"。验证：三条编号内条款逐字核对，`@Data`/`callSuper`/`serialVersionUID` 三个关键词在 A2-2 中均出现
- [x] 5.4 `P8` 去重：删掉与 `A2-2`① ②、`B6` 逐字重复的 3 条强制（继承场景 `callSuper=true`、继承类禁 `@Data`、只用 Jackson），`P8` 只保留一条带编号的强制"`P8-1` 日期字段统一 ISO-8601（`yyyy-MM-dd'T'HH:mm:ss.SSSZ`，`@JsonFormat` 或全局配置），Lombok 约束见 `A2-2`、JSON 库见 `B6`"。验证：`P8` 节内不再出现 `callSuper`、`@Data`、`Fastjson` 三处同义条款；条款区无"无档位"的叙述行
- [x] 5.5 `A6-4` 改写为存量清零：目标文字"日志声明统一 `@Slf4j`（Lombok 已由父 pom 提供），禁 `LoggerFactory.getLogger(X.class)` 手写声明；存量 26 处已一次性迁完，例外仅 `Slf4jAuditLogger`（命名 logger `AUDIT`，按 logger 名路由审计）与需要 `ch.qos.logback.classic.Logger` 具体类型的测试（挂 `ListAppender`/调级别）。禁 `System.out`、`printStackTrace`；统一 SLF4J + `config/logback-common.xml`"。验证：正文不再出现"存量 26 处不单开改写任务/改动该文件时一并迁移"
- [x] 5.6 版本升 `v1.0.6`（frontmatter `metadata.version`、标题、版本行三处一致）并只写**一条**变更日志：日期 2026-12-26、变更点（Lombok 由"分场景允许"改为"全项目全注解启用"、`P8` 三条重复项并入 `A2-2`/`B6`、`A6-4` 存量清零 + 3 处例外）、触发原因（`add-gateway-observability`）、来源变更名；同条日志记明"lombok 由父 pom 供 9 模块继承，rdmp 另有重复声明（等价），本次未改 pom"。验证：三处版本号均为 1.0.6，变更日志最新条目日期与文件修改所属变更一致
- [x] 5.7 条款计数复核（本次**预期会变**）：改前 `^- 【强制】` 67 条、`^- 【推荐】` 11 条、总行 198；改后实测 **64 / 11 / 197**（`P8` 净减 3 条强制；总行比预期的 195 多 2 行，原因是变更日志新增 v1.0.6 条目 1 行 + 其后分隔空行 1 行，已逐条对账）。验证：复跑计数命令，实测值与上述记录一致
- [x] 5.8 规约与主规格一致性：`openspec validate --all --strict` 与 `openspec validate dev-standards --type spec --strict` 均通过；主规格无需改条款正文（其 7 条要求是治理要求，不含条款内容）。验证：两条命令均返回通过，且 `openspec/specs/dev-standards/spec.md` 零改动

## 6. 集成回归

- [ ] 6.1 全量单测与打包：`mvn -o clean test`、`mvn -o -q -DskipTests package`。验证：全绿，用例数不少于改前（记录改前/改后 surefire 统计，新增用例均被计入）
- [ ] 6.2 冒烟：`scripts/e2e-smoke.ps1` 与 `scripts/smoke-rdmp.sh`。验证：两项先在同一环境各跑一次取基线（记录 PASS/FAIL 数），改后重跑结果不劣于基线
- [ ] 6.3 日志契约实测：按 `ops-observability` 四个新 Scenario 各跑一次，逐条核对字段与级别。验证：`grep 'gateway.route'`、`grep 'gateway.route.miss'`、`grep 'gateway.rate-limit.rejected'`、`grep 'gateway.rate-limit.rejected.summary'` 各命中预期条数，且 `status=500` 的那条为 `ERROR`
- [ ] 6.4 脱敏实测：在路径里带手机号形态参数（如 `/api/rdmp/api/v1/requirements?phone=13812345678`）打一次。验证：INFO 级 `gateway.route` 中该号码为掩码，检索不到明文

## Workflow follow-up

- 评审通过后执行 `openspec archive add-gateway-observability`，归档时确认 `openspec/specs/ops-observability/spec.md` 新增 4 条要求、`openspec/specs/gateway-rate-limit/spec.md` 两条要求已按三前缀同步，再移动目录。
- 按批次提交：批 1（网关日志）、批 2（`@Slf4j` 迁移）、批 3（规约 v1.0.6）三个 commit，`git show --stat` 各自不夹带其它批次。
- `gateway-rate-limit` 中"限流仅作用于 Agent 路由"这一标题为兼容 delta 合并保留原文，如团队要改名，另开一个只做重命名的变更。

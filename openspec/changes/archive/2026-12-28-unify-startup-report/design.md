# Design

## Context

现状（详见 `proposal.md` - Why）：

- 五个入口类：`AgentApplication`（:8081，组件扫描 `com.nxch.agent`，已把 `RuntimeApplication` 排除）、`RuntimeApplication`（:8082，`scanBasePackages` 只有 `runtime` 与 `core`）、`GatewayApplication`（:8080）、`RdmpApplication`（:8084）、`GraphApplication`（:8085）。
- 只有 `app` 有 `com.nxch.agent.app.config.StartupInfoPrinter`（`@Component` + `@EventListener(ApplicationReadyEvent)`），banner 与端口写在类里；`gateway`、`rdmp` 的依赖只到 `common`，无法复用 app 的实现。
- `common` 是 `dev-standards` 规定的无业务叶子：只能被依赖、不依赖本项目其他模块，承载配置资源、脱敏、信封、分页、链路上下文等横切件；目前只有 slf4j + logback（provided）+ starter-test，且 `logback-spring.xml`、`config/*.yml` 都从这里被各服务引用。
- 技术基线：Spring Boot 4.2.1、Java 21。已核对 `spring-boot-4.2.1.jar` 中 `ApplicationReadyEvent.getTimeTaken()` 返回 `Duration`、`SpringApplication.getMainApplicationClass()` 存在；`spring-boot-autoconfigure-4.2.1.jar` 的自动配置清单资源仍是 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`。
- 启动失败的输出（`ApplicationFailedEvent`）发生在上下文创建/刷新失败时，任何 bean 都还没就绪。

## Goals / Non-Goals

**Goals:**

- 五个服务启动成功后输出的启动报告，来自同一份代码、同一格式、同一字段顺序。
- 报告里的端口是进程实际监听端口；服务名、profile、耗时都有明确取值口径与回退值。
- 接入方式对四个非 app 服务是零代码改动；后续新增启动类时不需要额外操作即可获得报告。
- 与 `dev-standards` 的模块边界一致：实现只在 `common`，不新增共享模块。

**Non-Goals:**

- 不接管启动失败输出（Boot 的失败堆栈保持原样）。
- 不关闭/替换 Spring Boot 自带 banner。
- 不把启动报告做成健康检查或就绪探针的一部分（那是 actuator 的职责）。
- 不打印配置明细、数据源、密钥或环境变量。

## Decisions

### D1 采用 `common` 的自动配置注册，而不是各启动类显式调用

候选：

1. 各 `main` 里显式调用 `StartupReport.print(ctx)`：五处重复调用、新增启动类容易漏；`common` 仍要引 Spring 类型。
2. `common` 里放 `@Component` + 各服务补 `scanBasePackages`：`runtime`/`gateway`/`rdmp` 都要改扫描配置；`app` 扫 `com.nxch.agent` 会扫到同一批类，反而制造重复注册。
3. 自动配置（选定）：`common` 提供 `@AutoConfiguration` 类，清单落在 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`。五个服务只要 classpath 上有 `common` 就自动获得，新启动类天然继承。

选 3 的理由：唯一实现、零接入代码、与「共享横切件进 common」的规约一致；显式调用方案把「统一」交给纪律而不是机制。

### D2 自动配置类必须从 `app` 的组件扫描中排除

`AgentApplication` 的 `@ComponentScan(basePackages = "com.nxch.agent")` 会把 `com.nxch.agent.common.startup` 下的 `@AutoConfiguration` 类当成普通 `@Configuration` 再注册一次，与自动配置导入形成同名 bean。

做法：在 `AgentApplication` 现有 `excludeFilters` 里追加一条 `ASSIGNABLE_TYPE`（与它排除 `RuntimeApplication` 的写法一致）。其余四个服务不扫 `com.nxch.agent.common`，无需处理。

兜底：若实测仍出现 `BeanDefinitionOverrideException`，不改 `spring.main.allow-bean-definition-overriding`，而是把自动配置类移出 `com.nxch.agent` 包根（例如 `com.nxch.startup`）——这是最后手段，会破坏包名一致性，故只在验证失败时启用。

### D3 属性绑定用 `@EnableConfigurationProperties`，不用 `@ConfigurationPropertiesScan`

`GraphApplication` 扫 `com.nxch.agent.graph`，`RuntimeApplication` 显式限定 `com.nxch.agent.runtime`，都不会扫到 `common` 的 `@ConfigurationProperties`。因此开关直接用 `@ConditionalOnProperty(prefix = "agent.startup.report", name = "enabled", matchIfMissing = true)` 判定是否注册 bean，不新增属性类，也不依赖各服务的扫描范围。

### D4 输出形态：一次 `log.info`，banner 与报告行同一消息

```
<ASCII banner 块>
service.started name=echannel-agent-runtime port=8082 profiles=newland costMs=8321
```

- 单次调用保证 banner 与报告行在文件 appender 里相邻、不被其它线程的日志行截断。
- 字段固定顺序、`key=value`、空格分隔；事件名 `service.started` 作为检索锚点（`grep service.started`）。
- banner 沿用 `app` 现有图案，常量移入 `common`，`app` 的类删除；图案内容属展示细节，不入规格。
- 不额外增加「×× 已启动」这类自然语言行：报告行本身就是结论，多一行只会让「一条启动报告」的约束失效。

### D5 取值口径与回退

| 字段 | 取值 | 回退 |
| --- | --- | --- |
| `name` | `Environment.getProperty("spring.application.name")` | 空白时取 `event.getSpringApplication().getMainApplicationClass()` 的简单类名；再为空取 `application` |
| `port` | `WebServerApplicationContext.getWebServer().getPort()`（运行时实际绑定值，含 `--server.port` 覆盖与随机端口） | 非 Web 上下文或 `port <= 0` 时输出 `unknown`，不填 0、不回落配置值 |
| `profiles` | `Environment.getActiveProfiles()` 以 `,` 连接 | 空数组输出 `default` |
| `costMs` | `ApplicationReadyEvent.getTimeTaken().toMillis()` | 为负时输出 `0` |

服务名取自各服务既有 `spring.application.name`（app 为 `echannel-agent`，其余带模块后缀），无需新增配置项。

### D6 `common` 的依赖只加编译期 `provided`

`spring-boot`、`spring-boot-autoconfigure`、`lombok`（`@Slf4j`）全部 `provided`：五个服务运行时本来就带 Spring Boot，`provided` 不向使用方传导、不改它们的运行期依赖树；`common` 仍不依赖任何 `com.nxch:echannel-agent-*` 坐标。版本由父 pom 的 `spring-boot-dependencies` BOM 管理，不写死版本号。

### D7 分层：纯格式化与 Spring 胶水分开

- `StartupReport`：banner 常量 + `render(name, port, profiles, costMs)` 纯函数，以及 `normalizeName`/`renderPort`/`renderProfiles`/`renderCost` 四个回退规则——不依赖 Spring，单测直接覆盖。
- `StartupReportPrinter`：`ApplicationListener<ApplicationReadyEvent>`，只负责从事件里取环境、WebServer、耗时，再交给 `StartupReport`；不加 `@Component`，只由自动配置 `@Bean` 产出（避免 `app` 扫描重复注册）。

## Risks / Trade-offs

- [自动配置类被 `app` 扫描重复注册，启动报 `BeanDefinitionOverrideException`] → D2 的 `excludeFilters` 先行；启动冒烟必须包含 `app` 且日志里 `service.started` 恰好一条。
- [`provided` 依赖在某服务运行时缺失，自动配置类加载失败] → 五个服务均由 `spring-boot-starter-web`/`gateway` starter 带入 spring-boot；任务中核对各服务 `mvn dependency:tree` 含 spring-boot，并以五服务启动冒烟为最终判据。
- [Spring Boot 4 自动配置清单被读取但类不生效（静默不输出）] → 冒烟逐个服务 `grep service.started`；缺失即视为失败，不靠「日志没报错」判定成功。
- [banner 与 Boot 默认 banner 重复，日志显得啰嗦] → 与 `app` 现状一致，且保留 Boot banner 对既有日志解析脚本零影响；如需更干净，另开变更统一关掉 Boot banner（本次不做）。
- [`costMs` 表示到 `ApplicationReadyEvent` 的耗时，不含上下文关闭/预热后的首请求] → 口径写进规格与 README，避免运维把它当成「接口可用时间」。
- [多进程同机演示时五条报告混在同一份控制台] → 报告行带 `name`，脚本侧按 `name` 区分；`scripts/demo-up.ps1` 若需汇总，后续再按 `service.started` 抓取（本次不改脚本）。

## Migration Plan

1. `common` 加依赖与 `com.nxch.agent.common.startup`、自动配置清单；`mvn -q -pl echannel-agent-common -am test` 通过。
2. 删除 `app` 的 `StartupInfoPrinter`，`AgentApplication` 的 `excludeFilters` 追加自动配置类；`app` 单测与启动冒烟确认只剩一条报告。
3. 其余四个服务不改代码，逐个启动确认报告（端口、`name`、`profiles` 与实际一致）。
4. 回滚：删除自动配置清单文件即可关闭全部服务的报告（bean 不再注册），无需回滚业务代码；或按服务设 `agent.startup.report.enabled=false`。

## Open Questions

- 是否需要在 `scripts/demo-up.ps1` 启动汇总里也按 `service.started` 打印五个服务的就绪状态？留待实现后按演示需要决定，不影响本次规格与任务。

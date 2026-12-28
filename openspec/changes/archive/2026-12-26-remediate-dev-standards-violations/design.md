# Design

## Context

动机与缺陷清单见 `proposal.md - Why`，行为契约见三份 delta（`specs/model-channel-output-integrity`、`specs/ops-observability`、`specs/rdmp-requirement-management`）。下列现状决定实现方式，均为本次实测：

- **审核基准**：`.claude/skills/dev-standards/SKILL.md` v1.0.5（现行正文）。文档自身声明"条款与实现冲突时以实现为准，登记条款待修订"，因此本次只改代码，不改正文。
- **模型通道现状**：`echannel-agent-model` 有 4 个 `RawModelGateway` 实现——`DashScopeRawModelGateway`（OpenAI 兼容，自带 `RestClient`）、`OllamaRawModelGateway`（自带）、`AgnesRawModelGateway`/`NewlandRawModelGateway`（都继承 `AnthropicMessagesGateway`，构造时把 `RestClient` 交给父类）。只有 `NewlandRawModelGateway.java:49-54` 显式建了 `HttpClient` 并设 `connectTimeout` 后包成 request factory；另外三个是 `RestClient.builder().baseUrl(...).build()`。
- **出站追踪现状**：`HttpJsonRpcA2aClient.java:99`、`RdmpClient.java:120/132` 都写了 `X-Trace-Id`；`echannel-agent-model` 全模块 grep 零命中，4 个通道只设鉴权头。
- **rdmp 兜底现状**：`GlobalExceptionHandler.java:64-71` 的 `Exception` 分支把 `e.getClass().getSimpleName()` 拼进 `ApiResponse.fail(500, ...)`；同模块的 `BizException`/`IllegalArgumentException` 分支已是可读中文。
- **包结构现状**：`echannel-agent-runtime` 27 个类，22 个在 `com.nxch.agent.app.*`（`config`4 / `conversation`1 / `dialogue`6 / `rdmp`10 / `session`1），5 个在 `com.nxch.agent.runtime.*`；`com.nxch.agent.common.config` 这个包在 app（`StartupInfoPrinter`）与 runtime 各有一半，其余四个子包只存在于 runtime。两个模块的 Spring 组件扫描根都是 `com.nxch.agent`，没有 FQCN 重名。
- **依赖与构建**：`app → runtime → {model,tools} → core`、`graph → core`、`rdmp → config` 均为单向，本次不动 `pom.xml`。
- **在飞冲突**：`add-gateway-observability` 正在改 `echannel-agent-gateway`（未提交的批 1：`RouteLogFilter`、`GatewayRouteResolver`、`RateLimitFilter`、`GatewayProps`、`application.yml`）与 `.claude/skills/dev-standards/SKILL.md`（计划升 v1.0.6）。

## Goals / Non-Goals

**Goals**

- 模型通道在任何上游不响应的情况下，都能在可控时间内以既有失败分类结束，而不是挂到网关超时。
- 模型侧日志能凭 `X-Trace-Id` 与本轮对话日志对齐。
- rdmp 任何 5xx 响应都不含异常类名；本地/生产配置里不再有明文默认口令。
- 模块与包一一对应，读 `import` 就能判断类归属哪个模块。

**Non-Goals**

- 不改 `@Slf4j` 相关任何代码（23 处迁移归 `add-gateway-observability` 批 3），不改该变更正在改的网关文件之外的东西。
- 不改 `.claude/skills/dev-standards/SKILL.md`，不升版本、不补 `P1` 新条款——避免与 v1.0.6 抢同一份正文。
- 不改类名、Bean 名、`@ConfigurationProperties` 前缀、HTTP 路径、响应 `code` 值域。
- 不改连接池/重试策略、不引入新依赖（复用 JDK `HttpClient` + Spring `JdkClientHttpRequestFactory`）。
- 不动【推荐】【参考】级偏离；不改已确认合规的项（见 D7 清单）。

## Decisions

### D1 超时由 model 模块内一个共享装配点提供，四个通道统一走它

新增 `ModelHttpClientPolicy`（`echannel-agent-model`，包内可见工厂 + 静态方法 `restClient(baseUrl, timeouts)`）：用 `HttpClient.newBuilder().connectTimeout(...)` 建客户端，再 `JdkClientHttpRequestFactory` 设 `readTimeout`，最后 `RestClient.builder().baseUrl(...).requestFactory(...)`。

- 理由：现在三个通道各自 `RestClient.builder()`，第四个自己建了一套 `HttpClient`——四份实现、三种写法，正是"没有单一装配点"造成的。收敛到一个工厂后，"有没有超时"变成工厂里的固定事实，评审不必逐个通道看。
- 配置键：`agent.model.<channel>.timeout-ms`（连接）与 `agent.model.<channel>.read-timeout-ms`（读取），缺省 3000 / 60000，均可被环境变量覆盖（`AGNES_TIMEOUT_MS` 等按现有 Newland 命名习惯给）。`NewlandRawModelGateway` 现有的 `agent.newland.timeout-ms` **保留不改**并在工厂里兼容读取，避免同一变更既加超时又改已有键。
- 备选：给每个通道各加一段建 `RestClient` 的样板 → 否决：三处重复，下次新增通道还会漏。
- 备选：用 `RestClient.Builder` 的 `@Bean` 全局配置 → 否决：模型通道与 `RdmpClient` 的超时诉求不同（前者长、后者短），一个全局 Bean 会把两种口径焊死。

### D2 出站 `X-Trace-Id` 在同一个工厂里注入，不在各通道业务代码里写

`ModelHttpClientPolicy` 同时给 `RestClient` 装一个 `ClientHttpRequestInterceptor`：从 `TraceContext.traceIdOr("-")` 取值为 `X-Trace-Id`。通道实现代码保持"只设鉴权头"的现状。

- 理由：`P4-1` 要求全链一个标识；拦截器保证"以后新增通道自动带上"，而逐通道 `.header(...)` 是同一类遗漏的复发点（这次就是 3/4 通道漏了）。
- 备选：在各通道 `chat()` 里 `.header("X-Trace-Id", ...)` → 否决：与上面同因，且把横切关注点塞进协议适配代码。
- 注意：`TraceContext` 在 `core`（`com.nxch.agent.core.guard`），`model` 已依赖 `core`，不新增依赖。

### D3 rdmp 500 文案与 app 对齐，异常只进日志

`Exception` 分支改为 `ApiResponse.fail(500, "服务暂时不可用，请稍后重试。")`，与 `app/.../GlobalExceptionHandler.java:83` 逐字一致；`log.error` 保持"消息带 traceId + 异常对象作为最后一个参数"（现状已符合 `A6-3`）。

- 理由：两个服务的兜底文案不一致，前端和联调方无法用一句话判定"是不是同一个兜底"。`P4-3` 禁输出类名的目的是可读性，不是隐藏排查线索，线索留在日志里足够。
- 备选：把三个 `ApiResponse`/`GlobalExceptionHandler` 合并成一个公共实现 → 否决：`P4-2` 明确"是否合并三份 `ApiResponse` 另议，不属本规约"，且会牵动 app/graph/rdmp 三个模块的包结构，与本变更的"合规整改"不是一回事。

### D4 `datasource.yml` 的 `password` 去掉默认值

`password: ${RDMP_DB_PASSWORD:123456}` → `password: ${RDMP_DB_PASSWORD}`，并在上方注释写明"无默认值：缺失即启动失败（P6-1）；本地开发由 `scripts/demo-up.ps1` 注入"。

- 理由：`P6-2` 禁把本地口令写进 yml；这份 yml 被 5 个服务 include，泄露面比单个 `application.yml` 更大。`P6-1` 要求"生产 profile 不设默认值，缺失即启动失败"，正好用同一条约束覆盖本地与生产。
- 连带改动：`scripts/demo-up.ps1`（及 `scripts/` 下同类启动脚本）在启动前设 `RDMP_DB_PASSWORD` 缺省值，`docs/` 的本地启动说明补一句。**这条属 `P6-3` 人工确认范围**，PR 里单独点名。
- 备选：保留 `123456` 但在注释里标"仅本地" → 否决：这正是当前状态，等于没改。

### D5 网关四条 route 的 `uri` 改环境变量占位，缺省值不变

`uri: http://localhost:8084` → `uri: ${GATEWAY_ROUTE_RDMP_URI:http://localhost:8084}`，其余三条同理。

- 理由：`B1` 要求"服务地址一律写进配置或环境变量"，app/runtime 侧已经这么做了（`${RDMP_BASE_URL:http://localhost:8084}`），网关是唯一例外。缺省值保持 localhost，单机 `demo-up` 体验不变。
- 冲突处理：`application.yml` 同时被 `add-gateway-observability` 批 1 修改（新增 `log-max-per-second`）。本变更只加 `uri` 四行 + 注释，**不改该文件其它行**，两个变更的 diff 不重叠；若批 1 尚未提交，按先提交批 1、再改 uri 的顺序做。
- 备选：把 route 表整体搬到独立 `gateway-routes.yml` → 否决：`spring.cloud.gateway.server.webmvc` 的 route 表位置固定，搬迁只是换个文件名，不解决硬编码。

### D6 包迁移用"整包移动 + 只改声明"，先补基线再动手

22 个类按 `app.<sub>` → `runtime.<sub>` 平移（子包名不变），改动范围限三样：`package` 声明、跨包 `import`、测试里的 `import`。类名、方法签名、Bean 名（默认由类名派生，类名不变即不变）、配置前缀（在 `@ConfigurationProperties` 注解上，与包无关）、HTTP 路径（在 `@RequestMapping` 里）全部不动。

- 顺序：先 `git mv` 目录（保留历史）→ 批量改 `package`/`import` → 逐模块编译 → 全量测试 → 启动 app/runtime 冒烟 → 最后才 `git add`。**先做一次改前的 `mvn -o clean test` 记基线**，否则"改完测试红了"分不清是新旧问题。
- 为什么安全：两个模块的组件扫描根都是 `com.nxch.agent`，改包不影响扫描；`@ConfigurationProperties` 前缀写在注解里；`app` 模块对 runtime 的依赖是 Maven 构件依赖，与包名无关。真正可能断的只有两类——硬编码类名字符串（如日志里写死 `com.nxch.agent.app.xxx`）和测试里按包路径定位资源，两个都要在动手前 grep 一遍。
- 备选：只迁 `config`/`conversation`/`session` 三个"明显属于 runtime"的包，`rdmp`/`dialogue` 留在 app 包 → 否决：留下 16 个类在 app 包下，等于把"部分正确"当成目标，下次评审仍判不一致。
- 备选：把 `dialogue`/`rdmp` 迁到 `com.nxch.agent.runtime.dialogue` 的同时重命名子包 → 否决：子包名一变，"只改声明"的边界就破了，回滚粒度也变粗。

### D7 明确"不改"的清单（审核结论的一部分）

逐条核对后确认合规、本次一律不动的项，写在这里是为了让评审能复核"为什么没改"：

| 项 | 结论 | 依据 |
| --- | --- | --- |
| `switch` 7 处 | 全为 arrow 形式且都带 `default` | `A5-1` |
| `System.out` / `printStackTrace` / 空 `catch` | 零命中 | `A6-4`、`A6-1` |
| `@Data` / `new BigDecimal(double)` / `SimpleDateFormat` / `Arrays.asList` 改集合 | 零命中 | `A2-2`、`A2-3`、`A4-3`、`A3-1` |
| 线程池 | 2 处 `newSingleThreadScheduledExecutor` 均自带命名守护线程工厂 | `A4-1` 允许的定时器例外 |
| 模块依赖方向、rdmp 独立性 | 单向，rdmp 只依赖 config | `P1-1`、`P1-4` |
| `RawModelGateway` 注入面 | 仅 `model` 模块内部与 `GuardedModelGateway` | `P2-1` |
| SQL 注入面 | 无 XML mapper，`${}` 仅出现在 logback 属性 | `P5-1` |
| `UPDATE`/`DELETE` | 均带 `WHERE`（含 `WHERE stat_date = ?`） | `P5-2` |
| 乐观锁 | `@Column(version = true)` 生效，冲突回 1005 | `P5-4` |
| ThreadLocal | `core`/`rdmp` 均无遗留（由各 `TraceIdFilter` 清理） | `A4-2` |
| 前端 HTTP 出口 | 组件内零 `fetch`/裸 URL，仅 `config.ts` 注释提到地址 | `P7-1` |
| 三份 `ApiResponse` 字段 | 均为 `{code, message, data, traceId}` | `P4-2` |
| 工具名唯一性 | `rdmp_requirement_{search,write_opinion,persist,create,approve,query}` 无重名 | `P3-1` |

观察项（不构成违规，本次不改，登记在此）：`graph` 的 `ApiResponse.ok/fail` 多一个 `traceId` 形参，与 app/rdmp 签名不同；`rdmp_requirement_query`（runtime）与 `rdmp_requirement_search`（rdmp MCP）语义重叠但不同名。

## Risks / Trade-offs

- **去默认口令后本地起不来**（D4）→ 缓解：同批改 `scripts/demo-up.ps1` 注入缺省值，并在 `docs/` 启动说明里写清；CI/新人第一次跑必须先看这条。
- **包迁移破坏未提交的改动**（D6 与 `add-gateway-observability` 的批 1 并存）→ 缓解：批 1 只动 gateway，与 runtime 无交集；迁移前 `git stash list`/`git status` 确认为空，迁移用独立 commit。
- **`@ConfigurationProperties` 的 `@EnableConfigurationProperties` 或扫描入口写在 app 模块**（D6）→ 风险：只改包声明后，若存在按包名精确扫描（`@ComponentScan("com.nxch.agent.app")`）的配置，22 个类会集体不注册、应用照常启动但功能缺失。缓解：动手前 grep `@ComponentScan`/`basePackages`/`scanBasePackages`，并在冒烟时核对 `/actuator/beans` 里 22 个 Bean 是否存在，而不是只看"启动成功"。
- **超时缺省值可能偏小**（D1 读取 60s）→ 理由：思维链模型单轮常见 20–60s；`qa-conversation-copy` 的整轮超时默认不低于 120s，通道读取超时必须小于它。若实测偏紧，调配置不改代码。
- **网关 uri 占位符拼错导致 404**（D5）→ 缓解：缺省值与原值逐字一致，不设环境变量时行为不变；冒烟覆盖四条 route 各打一次。
- **rdmp 500 文案变化影响前端断言**（D3）→ 缓解：`code` 不变，前端若按 `code` 判定不受影响；若有按 `message` 前缀断言的测试，同批修。
- **审核未覆盖的动态行为**（并发、事务边界、虚拟线程下的 ThreadLocal 传递）→ 本次审核是静态逐条核对，不做压测与并发评审；这些留给后续的性能/并发专项。

## Migration Plan

```
批 1  模型通道：ModelHttpClientPolicy（超时 + trace 拦截器）+ 四通道接入 + 配置键 + 单测
批 2  rdmp 兜底文案与 datasource.yml 去默认口令 + 脚本/文档
批 3  网关 route uri 占位（先确认 add-gateway-observability 批 1 已提交）
批 4  runtime 包迁移（先记 mvn test 基线）+ 扫描入口核对 + 冒烟
```

回滚：每批一个 commit，`git revert` 单批即可。批 1/2/3 互不耦合；批 4 必须整批回滚（半迁移会编译失败）。

## Open Questions

- `agent.model.<channel>.timeout-ms` 的缺省 3000/60000 是经验值，需要在真实通道上跑一次长回答再定；只影响缺省值，不动契约与任务拆分。
- 是否要给"模块↔包名一致"补一条 `P1` 条款：需等 `add-gateway-observability` 的 v1.0.6 落地后另开变更，本次只留待办不写正文。

# Design

## Context

见 `proposal.md` 的 Why。与设计相关的现状与约束：

- 根目录为 7 个 Maven 模块：`common`、`core`、`app`、`runtime`、`graph`、`rdmp`、`gateway`；前端 `echannel-agent-web` 独立构建，Vite 代理 `/api` → `http://localhost:8080`。
- 5 个后端启动类：`AgentApplication`（8081）、`RuntimeApplication`（8082）、`RdmpApplication`（8084）、`GraphApplication`（8085）、`GatewayApplication`（8080）。`app` 已依赖 `runtime`，其 `@ComponentScan(basePackages = "com.nxch.agent")` 已扫描全局包并排除 `RuntimeApplication`。
- 跨进程调用点：
  - `runtime` 的 `RdmpClient` 通过 `RestClient` 调 RDMP `:8084` 的 `/api/v1/requirements*`；
  - `graph` 的 `RdmpRequirementWorkflowTools`（`agent.workflow-tools.mode=rdmp`）通过 `java.net.http.HttpClient` 调 RDMP REST；
  - `graph` 的分析委托通过 `A2aClient`（`HttpJsonRpcA2aClient`）按 runtime AgentCard 调 `:8082` 的 A2A；
  - `gateway` 的 Spring Cloud Gateway MVC 按 4 条 yml 路由做 `StripPrefix=2` 转发，并对 `/api/agent|graph|runtime/**` 限流、对 `gateway.route`/`gateway.route.miss` 打日志；
  - `app` 的 `agent.runtime.mode=a2a` 通过 `A2aAgentRuntime` 调 `:8082`（默认 `embedded` 已在本进程）。
- 冲突点：
  - `runtime` 与 `graph` 都在根路径暴露 `/a2a`、`/.well-known/agent-card.json`（`runtime` 另有 `/agui`）；
  - `app` 与 `rdmp` 各有一个 `GlobalExceptionHandler`（同名 Bean）；
  - `agent.a2a.base-url` 同时被 `GraphA2aProperties`（默认 8085）与 `A2aRuntimeEndpoint`（默认 8082）读取；
  - `graph`/`rdmp`/`gateway` 的 `spring-boot-maven-plugin` 未配置 `classifier`，repackage 会以可执行 boot jar 覆盖主 artifact，`app` 无法直接依赖其类；
  - `graph`、`rdmp`、`gateway`、`runtime` 各自都有根 `application.yml`（`graph` 还有 `application-local.yml`），在聚合 classpath 下同名资源无法可靠合并；
  - `runtime` 有 `AgentProperties`/`RdmpProperties`/`ConversationProperties`，`graph` 有 `GraphA2aProperties`/`RequirementWorkflowToolsProperties`/`WorkflowCheckpointProperties`，`gateway` 有 `GatewayProps`，被 `@ConfigurationPropertiesScan("com.nxch.agent")` 扫描时需确保前缀与键值可控。
- 约束：不新增第三方依赖；保留既有业务接口路径与错误码；前端不改；`dev-standards` 要求按编号可判定的依赖边界（详见 spec delta）。

## Goals / Non-Goals

**Goals:**

- 单进程、单可执行包 `echannel-agent-app/target/echannel-agent.jar`、单端口默认 `8080` 运行全部后端能力。
- 对外保持 `/api/{agent,rdmp,graph,runtime}/**` 旧前缀与 `StripPrefix=2` 等价语义、限流行为、Trace/User 头透传与协议端点。
- 模块间改为进程内调用并保持错误码、授权、幂等、事务与失败可读语义。
- 处理所有装配冲突（启动类扫描、同名 Bean、同路径映射、配置合并），保留各模块独立启动作为回退。
- 启动脚本、容器、冒烟脚本与 README/版本说明同步为单体口径。

**Non-Goals:**

- 不把前端产物打进后端 jar（前端继续独立构建，Vite 代理 8080）。
- 不做物理单模块合并，不移动既有包路径与业务代码。
- 不改业务需求、数据库结构、模型通道与前端功能。
- 不实现新增能力（审计落库、脱敏可逆映射表、审批落库与消息通知仍不在本版本）。
- 不引入服务注册与发现或第二套 RPC 框架。

## Decisions

### D1：形态选择——模块化单体（app 为聚合组装根）

- `app` 成为唯一聚合启动模块，依赖 `common`、`core`、`runtime`、`graph`、`rdmp`、`gateway`，只打包一个可执行 jar。
- 保留 7 个 Maven 模块与既有包路径；`runtime`/`graph`/`rdmp`/`gateway` 的独立启动类与默认端口保留，作为兼容/回退形态（不在默认脚本中启动）。
- 为让 `app` 能依赖其他服务模块，给 `graph`、`rdmp`、`gateway` 的 `spring-boot-maven-plugin` 增加 `<classifier>exec</classifier>`（与 `runtime` 一致）：主 artifact 为普通 jar 供依赖，独立可执行包为 `*-exec.jar`。独立启动脚本/说明同步该文件名。
- 备选（否决）：彻底合并为单一 Maven 模块（破坏既有模块边界与历史排版）；仅把五进程塞进同一 JVM 仍走回环 HTTP（未满足进程内调用要求）。

### D2：单进程入口——进程内入口过滤链，而非 Spring Cloud Gateway 自回环转发

- 在单体内新增入口路由过滤器链（条件装配，默认在单体启用）：`Trace/User 头` → `限流` → `前缀重写` → `路由日志/未命中日志` → 目标 Controller。
- 路由映射保持旧前缀语义：
  - `/api/agent/<rest>` → 去掉 `/api/agent` 两段，内部 `/<rest>`（app Controller 不动）；
  - `/api/rdmp/<rest>` → 去掉 `/api/rdmp` 两段，内部 `/<rest>`（rdmp Controller 不动）；
  - `/api/graph/<rest>` → 去掉 `/api/graph` 两段，内部 `/<rest>`（graph 的 `/api/v1/workflows/**` 不变）；仅对 graph 的冲突协议端点加模块路径 `/graph/**`（`/graph/a2a`、`/graph/.well-known/agent-card.json`），入口将 `/api/graph/a2a`、`/api/graph/.well-known/agent-card.json` 重写到 `/graph/...`；
  - `/api/runtime/<rest>` → runtime 端点统一挂 `/runtime/**`（`/runtime/a2a`、`/runtime/.well-known/agent-card.json`、`/runtime/agui`），入口将 `/api/runtime/<rest>` 重写到 `/runtime/<rest>`。
  - 未匹配 `/api/**` → 404 + `gateway.route.miss`。
- 重写使用 `HttpServletRequestWrapper` 重写 `requestURI`/`servletPath`，不发起回环 HTTP；不启动第二个 WebServer。
- 限流复用 `TokenBucket` 语义（三前缀同桶、`/api/rdmp/**` 与 `/actuator/health` 豁免、`gateway.rate-limit.*` 配置、结构化 429、`gateway.rate-limit.rejected` 日志），过滤链顺序保证被拒请求不进入业务能力、不产生 `gateway.route`。
- `gateway.route` 在单体形态下 `upstream` 写进程内目标标识（`inprocess://agent`、`inprocess://rdmp`、`inprocess://graph`、`inprocess://runtime`），其余字段（`route`、`method`、`path`、`status`、`costMs`）与级别规则保持不变。
- 独立 `gateway` 进程保留原 Spring Cloud Gateway MVC 路由与日志实现不变。
- 备选（否决）：让 Gateway MVC 路由指向 `http://localhost:${server.port}` 自身（端口自冲突与回环、同进程无法同时监听 8080 两次，且 `StripPrefix` 后仍需处理协议路径冲突）。

### D3：模块间进程内调用——端口接口 + app 装配进程内实现

- 原则：调用方模块依赖端口接口，不依赖被调服务模块；进程内实现只在 `app` 聚合层装配；HTTP 实现保留用于独立启动与回退。
- 具体端口与实现：
  1. **runtime → RDMP**：把 runtime 的 `RdmpClient` 抽象为接口（保留同模块 DTO 与 `ToolException`/`RdmpUnavailableException` 语义），HTTP 实现保留为默认独立启动实现；`app` 提供进程内实现，调用 rdmp 的 `RequirementService`/查询服务（不走 DAO，保留校验、乐观锁、审批人软约束、历史与事务），错误码与文案保持不变。
  2. **graph → RDMP**：`RequirementWorkflowTools` 已是 graph 内接口；新增进程内实现（由 `app` 装配，或在 `agent.workflow-tools.mode=inprocess` 下由 app 注册），复用 rdmp 服务层，保持 `after-persist`、版本校验、驳回/审批错误语义。单体默认 `agent.workflow-tools.mode=inprocess`；`rdmp`/`local` 保留。
  3. **graph → runtime（分析委托）**：`A2aClient` 已有接口；`app` 注册进程内 `A2aClient` 实现，直接调用 runtime 的 A2A 服务逻辑（复用 `A2aRuntimeEndpoint` 的任务登记、任务去重、GetTask、只读分析解析与元数据），不经过 HTTP；保留任务标识派生、轮询预算、`delegate-enabled=false` 回退与失败可读分支。对对外 A2A 端点无影响。
  4. **app → runtime**：默认 `agent.runtime.mode=embedded`（已在同进程）；`a2a` 模式在单体中由进程内 `A2aClient` 适配或固定为 embedded 兼容，不依赖 8082。
- 开关：`agent.monolith.inprocess`（默认 `true`）；为 `false` 时回退到原有 HTTP 客户端实现（用于兼容验证与回退，需独立服务在运行）。
- 备选（否决）：服务模块互相直接引用（违反依赖边界且增加耦合）。

### D4：装配与配置去冲突

- `AgentApplication` 的 `@ComponentScan` 排除其他 4 个 `@SpringBootApplication` 启动类（`RuntimeApplication`、`GraphApplication`、`RdmpApplication`、`GatewayApplication`），避免重复组件扫描/自动配置。
- 同名 Bean 冲突：
  - `app` 与 `rdmp` 的 `GlobalExceptionHandler`：重命名或通过 `@RestControllerAdvice(basePackages = ...)` 限定作用域并显式 Bean 名，确保各自只处理本模块 Controller 的异常，不互相拦截；实现前先启动扫描全部同名 Bean（`@Component`/`@Configuration`/`@Bean`/`@RestControllerAdvice`）形成清单。
  - 其余潜在同名（如 `TraceIdFilter`、`CorsConfig`、配置类名）按同一清单处理：重命名/显式 Bean 名/合并，不通过关闭扫描或复制实现规避。
- 路径冲突：`runtime`/`graph` 的 A2A/AgentCard/AG-UI 控制器按 D2 加模块路径前缀（`/runtime/**`、`/graph/**`），其余控制器路径不变。
- 配置：
  - `app` 的 `application.yml` 作为唯一权威根配置：`server.port: 8080`、`spring.application.name: echannel-agent`、`spring.config.import` 导入 `config/logging.yml`、`config/redis.yml`、`config/datasource.yml` 与各模块专属配置（`config/runtime.yml`、`config/graph.yml`、`config/rdmp.yml`、`config/gateway.yml`）。
  - `runtime`/`graph`/`rdmp`/`gateway` 的根 `application.yml`（及 `graph/application-local.yml`）迁移为上述专属配置，消除聚合 classpath 下多份根 `application.yml` 的加载歧义；各模块独立启动时导入自己的专属配置。
  - 合并键值：`graph.checkpoint.*`、`agent.workflow-tools.*`（默认 `inprocess`）、`agent.a2a.*`（含 `task-store-dir`、`delegate-enabled`、超时参数）、`agent.decomposition.*`、`gateway.rate-limit.*`、`spring.jackson`（`Asia/Shanghai`）、`mybatis-flex`、`management.*`（`exposure.include: health,info,metrics`、`health.show-details: always`、`health.redis.enabled: false`）、`logging.level`（保留 `com.nxch.agent: DEBUG`、`AUDIT: INFO`、`com.nxch.agent.gateway: INFO`）。
  - 冲突键处理：新增 `agent.monolith.public-base-url`（默认 `http://localhost:8080`），`A2aRuntimeEndpoint`/`A2aGraphEndpoint` 在单体中用 `${public-base-url}/api/runtime` 与 `${public-base-url}/api/graph` 作为 baseUrl；`agent.a2a.base-url` 保留给独立启动；`agent.a2a.runtime-url`/`graph-url`、`agent.rdmp.base-url`、`agent.workflow-tools.rdmp-url` 等 HTTP 地址在单体中保留为兼容配置但不被进程内实现使用。
  - 既有 profile（`local`/`newland`/`agnes`/`prod`）与 `application-*.yml` 放在 `common` 的配置保持生效，环境变量占位符不丢失。

### D5：脚本、容器与文档

- `scripts/demo-up.ps1`/`.sh`：默认仅启动 `echannel-agent-app/target/echannel-agent.jar`（8080）与可选前端；端口占用检查/日志/停止只针对单进程与前端；保留 `-WithWeb`、`-Agui`、`-Profile`、`-SkipBuild`、`-Stop`；`-Embedded` 保留为兼容参数（单体内已无多进程语义，做提示/忽略）。独立启动 jar 名称变化（`-exec.jar`）在兼容分支同步。
- `Dockerfile`：补全所有模块的 `pom.xml` 复制以支持 `dependency:go-offline`，`EXPOSE 8080`，入口仍为 `app.jar`（即 app 模块 `echannel-agent.jar`）。
- 冒烟脚本：`e2e-smoke.*` 默认基址改为 `http://localhost:8080/api/agent`，`smoke-rdmp.sh` 改为 `http://localhost:8080/api/rdmp`；断言逻辑与路径不变。
- 前端：`vite.config.ts` 代理目标仍为 `http://localhost:8080`；AG-UI 路径 `/api/runtime/agui` 经入口重写后仍可达，无需改前端；验证 `npm run typecheck`、`npm run build`。
- `README.md`：模块结构表标注 `app` 为单体组装根与单进程端口；内网演示章节改为单进程启动；启动/健康检查/接口/调用链/与 Graph 边界/Gateway 路由等章节同步为单体口径；「版本说明」章节新增 `### monolith v1.0`（放在 `### graph-v1.0` 之前，最新版本在前），按版本汇总单进程、单可执行包、旧前缀入口、进程内调用、兼容边界（直连协议路径改为经旧前缀、独立启动保留）与不包含项，接口/命令/配置细节链接既有章节。
- `docs/ARCHITECTURE.md`、`spec.md` 中拓扑、模块、端口与跨进程描述同步为单体口径（只更新受影响事实，不重写全文）。

### D6：验证策略

- 单元测试全量 `mvn -q test`；为单体补充上下文启动测试（app 模块随机端口，验证全部 Controller/配置装配、无 Bean 冲突）与进程内调用测试（无 8082/8084 端口时创建/委托成功）。
- 实机验证单进程 `local` 启动：仅 8080 监听；`/actuator/health` UP；四类旧前缀均可达；A2A/AG-UI 端点经前缀可达；限流阈值与 429 响应；`service.started` 单条 `name=echannel-agent`；日志 `gateway.route` 为 `inprocess://*` 且 `traceId` 贯通。
- 独立启动回退验证至少覆盖一个服务（如独立 gateway + app）仍按原配置可用（可选）。
- 前端 `npm run typecheck && npm run build`；README 引用的章节与路径检索确认；`openspec validate --strict`。

## Risks / Trade-offs

- [Spring 上下文装配冲突：同名 Bean、重复扫描、重复自动配置、属性绑定歧义] → 先产出同名 Bean/路径/配置清单再逐一处理；新增单体上下文启动测试拦截回归。
- [多份根 `application.yml` 在聚合 classpath 下加载优先级不确定] → 迁移为 `config/<module>.yml` 专属配置并由 `app` 显式 `spring.config.import`；删除聚合 classpath 中重复根配置文件。
- [把可执行 boot jar 当作依赖导致编译失败] → 为 `graph`/`rdmp`/`gateway` 配置 `classifier=exec`（与 `runtime` 一致），主 artifact 保持普通 jar；同步独立启动脚本中的 jar 名称。
- [进程内调用绕过 HTTP 层的业务校验/事务/错误码] → 进程内实现必须调用被调模块服务层（保留 `X-User-Id` 透传语义、`:version` 乐观锁、审批人软约束、事务边界与错误码），不直接访问 DAO；用行为测试对照 HTTP 契约。
- [A2A 直连路径变更造成外部调用方破坏] → 旧前缀路径保留且 AgentCard 声明单体可达地址；在 README 与版本说明标注 BREAKING 变化；独立启动时原根路径仍可用。
- [单进程单点故障影响所有能力] → 面向内网演示/单机交付可接受；保留各模块独立启动与 `agent.monolith.inprocess=false` 回退路径。
- [测试/脚本硬编码 8081/8084 等端口] → 全仓检索并更新 demo/smoke/README 与相关测试；保留 `--server.port` 覆盖能力。
- [单体 jar 启动更慢、内存更高] → 接受并记录；沿用 JVM `-XX:MaxRAMPercentage=75`。

## Migration Plan

- 无数据库/数据迁移；`scripts/mysql/*` 不变。
- 实施顺序：构建与装配（pom/启动类/配置）→ 入口过滤链与协议路径 → 进程内调用适配 → 脚本/容器/文档/版本说明 → 全量验证。
- 回退策略：保留 HTTP 适配与独立启动能力；`agent.monolith.inprocess=false` 可回退到 HTTP 调用（需独立服务）；单体内各模块仍可单独启动；提交按步骤拆分便于回滚到拆分形态。

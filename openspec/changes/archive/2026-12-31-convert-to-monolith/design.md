# Design

## Context

当前仓库根 `pom.xml` 是 `packaging=pom` 的 7 模块聚合（`common`、`core`、`app`、`rdmp`、`gateway`、`graph`、`runtime`），JDK 21 + Spring Boot 4.2.1，另有独立前端 `echannel-agent-web`（Vue 3 + Vite）。五个 Spring Boot 进程分别监听 8080（gateway）、8081（app）、8082（runtime）、8084（rdmp）、8085（graph），前端经 Vite `/api` → gateway 按四条前缀 `StripPrefix=2` 转发。

已核实的事实与冲突点：

- 控制器路由在剥离网关前缀后**无路径冲突**：app 占 `/api/v1/{chat,chat/stream,conversations,admin}`，rdmp 占 `/api/v1/{requirements,requirements/**,dicts}`，graph 占 `/api/v1/workflows/**`，runtime 占 `/agui`、`/a2a`、`/.well-known/agent-card.json`。
- 横切件重复：`echannel-agent-app/.../GlobalExceptionHandler.java` 与 `echannel-agent-rdmp/.../GlobalExceptionHandler.java` 均注册多个相同异常类型；`echannel-agent-rdmp/.../TraceIdFilter.java` 与 `echannel-agent-runtime/.../TraceIdFilter.java` 均 `@Order(HIGHEST_PRECEDENCE)`；`logback-spring.xml` 有 3 份（common / gateway / rdmp）；`application.yml` 有 5 份。
- `AgentApplication` 已 `@ComponentScan(basePackages="com.nxch.agent")` 并排除 `RuntimeApplication`，说明 app 进程此前已具备扫描业务域全包的能力；`AgentScopeDialogueRuntime` 等通过 `agent.runtime.mode=embedded` 生效。
- 跨进程链路有四条：app→runtime（A2A JSON-RPC，`A2aAgentRuntime` + `HttpJsonRpcA2aClient`）、graph→runtime（A2A 委托，`A2aRequirementAnalysisDelegator`）、graph→rdmp（HTTP REST，`RdmpRequirementWorkflowTools`，另有 rdmp 侧 MCP server starter）、runtime→rdmp（HTTP REST，`RdmpClient`）。
- 关键业务约束不可退化：出网守门 `GuardedModelGateway`、审计与 `%mask` 脱敏、版本乐观锁、审批人校验、落库幂等、`submit-review` 后处理、统一信封 `{code,message,data,traceId}` 与业务错误码 1001–1010。

参见 proposal.md 的 Why 与 specs/ 的行为契约。

## Goals / Non-Goals

**Goals:**

- 后端构建、打包、启动、部署收敛为单一 Maven 模块与单一 Spring Boot jar。
- 对外只暴露一套 `/api/v1/**` 路由与单端口健康检查，去掉网关前缀与跨服务协议传输。
- 在消除跨进程边界的同时，保持守门、授权、幂等、乐观锁、错误码与日志链路语义不变。

**Non-Goals:**

- 不把 Vue 前端并入后端 jar；不替换前端框架或构建工具。
- 不改 DTO 字段、业务错误码语义、数据库表结构与 Redis 数据结构。
- 不引入注册中心、服务网格或新的 RPC 框架。

## Decisions

### D1 单模块 Maven 结构，保留原包路径

根 `pom.xml` 改为 `packaging=jar`、`artifactId=echannel-agent`，删除 `<modules>` 与内部 `com.nxch:echannel-agent-*` 的 `dependencyManagement` 条目；合并全部外部依赖（去重后统一版本），`spring-boot-maven-plugin` 绑定唯一 `mainClass=com.nxch.agent.app.AgentApplication`。7 个子模块的 `src/main/java`、`src/test/java`、`src/main/resources` 以 `git mv` 迁入根 `src/`，保留 `com.nxch.agent.{common,core,app,rdmp,graph,runtime}` 包路径。

- **理由**：包路径不变可使绝大多数 import 与单测零改动，同时 `git mv` 保留历史；包边界继续承载 `dev-standards` 的分层约束。
- **备选**：按域重命名为 `com.nxch.agent.monolith.*` 并重排目录——改动面大、收益低，不选。

### D2 唯一启动入口与扫描配置

保留 `AgentApplication` 作为唯一 `@SpringBootApplication`，注解收敛为 `@SpringBootApplication(scanBasePackages="com.nxch.agent")` + `@ConfigurationPropertiesScan("com.nxch.agent")`；删除 `RdmpApplication`、`GatewayApplication`、`GraphApplication`、`RuntimeApplication` 与 `@ComponentScan(excludeFilters=RuntimeApplication.class)`。

- **理由**：`AgentApplication` 已覆盖全包扫描与配置属性扫描，且既有应用测试与部署脚本均以它为入口。

### D3 配置与日志合并

根 `src/main/resources/application.yml` 以 app 的配置为基线，合并：server.port 8080、rdmp 的 `spring.jackson` 与 `mybatis-flex`、graph 的 `graph.checkpoint` 与 `agent.workflow-tools.after-persist`、单体限流 `agent.rate-limit.*`；`spring.config.import` 统一引入 `classpath:config/logging.yml`、`classpath:config/redis.yml`、`classpath:config/datasource.yml`。保留 `application-{prod,agnes,newland}.yml` 三个 profile。只保留 common 的 `logback-spring.xml` 与 `config/logback-common.xml`，`LOG_FILE_BASE=echannel-agent`、`serverPort=8080` 默认值；删除 gateway/rdmp 的薄壳与 `runtime` 可执行包 `<classifier>exec</classifier>` 配置。

- **理由**：`spring.config.import` 文档优先级高于主 `application.yml`，合并后继续沿用既有环境变量口径，避免逐项重调。
- **注意**：`config/logback-common.xml` 的 `conversionRule` 类路径 `com.nxch.agent.common.log.MaskingMessageConverter` 保持不变，需实测 `%mask` 不退化。

### D4 统一路由表与前端迁移

只保留剥离网关前缀后的业务路径，AG-UI 从 `/agui` 迁至 `/api/v1/agui`：

| 域 | 统一路径 |
| --- | --- |
| 对话与会话 | `/api/v1/chat`、`/api/v1/chat/stream`、`/api/v1/conversations/**`、`/api/v1/admin/**` |
| 需求平台 | `/api/v1/requirements/**`、`/api/v1/dicts/**` |
| 工作流 | `/api/v1/workflows/requirements/**`、`/api/v1/workflows/debug/**` |
| AG-UI | `/api/v1/agui` |
| 运维 | `/actuator/**` |

前端 `vite.config.ts` 的 `/api` 代理 target 由 `http://localhost:8080`（网关）改为单体端口；`src/api/client.ts`、`rdmp.ts`、`graph.ts`、`graphWorkflow.ts`、`agui.ts` 去掉 `/api/{agent,rdmp,graph,runtime}` 前缀；`src/api/http.ts` 与 `src/gateway/config.ts` 中网关相关注释与开关按实际收敛。

- **理由**：已核实四类控制器路径无冲突，统一到 `/api/v1` 使调用方无需记住四条前缀规则。

### D5 唯一异常处理器与唯一 TraceIdFilter

合并 `GlobalExceptionHandler` 为单一 `@RestControllerAdvice`，内部按请求路径前缀分派域语义：`/api/v1/requirements/**` 与 `/api/v1/dicts/**` 保留 rdmp 口径（`1006` 参数校验、`1001` 资源不存在、`BizException` 码表、日志含 `operator`）；其余路径保留 app 口径（`400` 参数错误、`404` 未匹配/会话不存在、`403` 工具拒绝、`503` 历史不可用）。统一 `UNEXPECTED_MESSAGE` 文案与 `NoResourceFoundException` 404 处理。

合并 `TraceIdFilter` 为唯一 `OncePerRequestFilter`（`@Order(HIGHEST_PRECEDENCE)`），合并两者对 `X-Trace-Id`、`X-User-Id`、`X-Task-Id` 的读取/回写与 `TraceContext` MDC 写入，在 `finally` 中清理。

- **理由**：两个 `@RestControllerAdvice` 对 `MethodArgumentNotValidException`、`IllegalArgumentException`、`NoResourceFoundException`、`Exception` 的重复映射会在单进程启动时抛 `Ambiguous @ExceptionHandler`；两个 `TraceIdFilter` 会重复造号或重复写响应头。
- **备选**：用 `@RestControllerAdvice(assignableTypes=...)` 隔离两个处理器——仍会留下两份同形入口与重复兜底，且路径与控制器包形态不一致时不稳，不选。

### D6 限流迁入应用入口过滤器

把 gateway 的 `RateLimitFilter` 与令牌桶实现迁入应用入口，注册为单体 Filter，作用路径改为 D4 的对话类集合（`/api/v1/chat`、`/api/v1/chat/stream`、`/api/v1/agui`、`/api/v1/workflows/**`），默认 `capacity=10`、`refill-per-second=5`、`log-max-per-second=20`，统一配置键 `agent.rate-limit.*`。拒绝响应保持 HTTP 429 + `code=4290` + 「请求过于频繁」中文文案 + `traceId`，事件名改为 `monolith.rate-limit.rejected` 与 `monolith.rate-limit.rejected.summary`。

- **理由**：保留保护 LLM 上游的 QPS 闸门，同时移除网关依赖（Spring Cloud Gateway WebMVC starter）。
- **风险**：原网关在业务进程之外限流，现与业务共享 JVM；令牌桶保持轻量且先于 Controller 执行，影响可控。

### D7 四条跨进程链路改为进程内调用

1. **app→runtime**：删除 `A2aAgentRuntime`、`A2aClientConfig`、`core.a2a.*` 与 `agent.runtime.mode=a2a` 分支；`ChatTurnOrchestrator` 直接注入 `AgentScopeDialogueRuntime`（`AgentRuntime` 实现），保留 `GuardedModelGateway` 出网守门。
2. **graph→runtime**：新增进程内 `RequirementAnalysisDelegator` 实现，按 `workflowId` 派生确定性任务与会话标识，复用既有去重/幂等语义，以空写授权调用运行时只读分析并返回结构化 `A2aProtocol.RequirementAnalysis`（仅保留该 DTO 或迁至 `graph.workflow`）；删除 `A2aGraphEndpoint`、`A2aRuntimeEndpoint`、`A2aRequirementAnalysisDelegator`、`A2aTaskStore`、`GraphA2aClientConfig`、`GraphA2aProperties` 与 `core.a2a`、`core.agui` 协议类。
3. **graph→rdmp**：新增进程内 `RequirementWorkflowTools` 实现，直接调用 RDMP `RequirementService`/`CommentService` 等受控服务方法，复用 `McpToolAuthorization`（按节点绑定工具权限）、`McpPersistIdempotency`（落库幂等）与 `RequirementWorkflowToolService` 的业务校验；删除 `RdmpRequirementWorkflowTools`、桩 `LocalRequirementWorkflowTools`、HTTP 配置 `agent.workflow-tools.*` 以及 `spring-ai-starter-mcp-server-webmvc` 与 `rdmp.mcp` 中仅服务 MCP 传输的类。
4. **runtime→rdmp**：`RdmpClient` 从 `RestClient` 改为进程内适配器，调用 RDMP 服务层并保留 `RdmpDtos` 与 `ToolException` 的 `RDMP code=NNNN` 归类；删除 `RdmpProperties` 与 `agent.rdmp.*` URL 配置。

- **理由**：进程内直接调用消除 A2A/MCP/REST 序列化、网络超时与端口依赖，且让授权校验在同一调用链上可审计。
- **边界**：被调用域 MUST 重新校验守门、工具白名单、写操作默认拒绝与审批人身份，不得因"来自同进程"而豁免（见 `monolith-in-process-collaboration`）。

### D8 依赖收敛与属性冲突处理

根 `pom.xml` 去重后保留：`spring-boot-starter-web/actuator/validation/data-redis/jdbc`、`spring-boot-configuration-processor`、`agentscope-core`、`spring-ai-alibaba-graph-core`、`spring-ai-bom` 与 `spring-ai-alibaba-bom`（仅版本管理）、`mybatis-flex-spring-boot4-starter:1.11.8`、`mysql-connector-j`、`jackson-databind:2.21.8`（防 AgentScope 拉低）、`lombok:1.18.46`（provided + repackage excludes）。移除 `spring-cloud-dependencies`、`spring-cloud-starter-gateway-server-webmvc`、`spring-ai-starter-mcp-server-webmvc`、`agentscope-extensions-agui`、`agentscope-agui-spring-boot-starter`、`agentscope-a2a-spring-boot-starter`。

`@ConfigurationProperties` 前缀 `agent`（`AgentProperties`）与 `agent.conversation`、`agent.rate-limit` 等细粒度前缀可共存；删除 `GraphA2aProperties`、`RequirementWorkflowToolsProperties`、`RdmpProperties` 后冲突面进一步收窄。启动后需核验所有 `@ConfigurationProperties` Bean 绑定无未绑定键导致的启动失败。

### D9 脚本、镜像与治理文档同步

- `Dockerfile`：由复制多个模块 `pom.xml` 改为直接 `COPY pom.xml .` + `mvn ... package` + `COPY --from=build /build/target/echannel-agent.jar app.jar`，`EXPOSE 8080`。
- `scripts/demo-up.sh`、`scripts/demo-up.ps1`、`scripts/run-local.sh`：由起 3–5 个进程/端口改为起单体 8080（可选 `--web` 起前端 5173），PID 文件与探活同步简化。
- `scripts/e2e-smoke.sh`、`scripts/e2e-smoke.ps1`、`scripts/smoke-rdmp.sh`：默认 `AGENT_BASE` 由 8081/8084 改为 `http://localhost:8080`，路径去掉前缀；补充 AG-UI 与限流断言。
- 文档与规约：`README.md`、`docs/ARCHITECTURE.md`（§9 五进程拓扑改写为单体拓扑）、`docs/项目运行测试方案.md`、`.claude/skills/dev-standards/SKILL.md`（版本递增 + 变更日志 + B1 与示例改写）、`.ai-collab/contracts/path-whitelist.json`、`.idea/*.xml` 同步。

## Risks / Trade-offs

- **[风险] 合并后 Bean 或配置键冲突导致启动失败** → 按 D3/D5/D8 先静态枚举同名类与重复前缀，逐批合并并以 `mvn -q test` 与单体启动冒烟验收；异常处理器与过滤器优先合并。
- **[风险] 进程内失败不再有网络隔离，单个请求的 OOM 或长耗时可能拖垮全局** → 保留模型通道连接/读取超时、`agent.dialogue.timeout-seconds` 与全局限流；虚拟线程配置保持开启；不在本次引入进程隔离。
- **[风险] 既有单测大量断言旧端口、A2A/MCP 端点与网关前缀** → 按模块分组迁移：先合并 common/core 测试，再逐域替换 A2A/HTTP 契约测试为进程内契约测试，最后统一前端与冒烟；每个任务组自带对应测试与文档更新。
- **[风险] 前端路径切换出现遗漏导致 404 或 CORS 问题** → 统一 D4 路径表，全局搜索旧前缀归零，并以控制台实际发起对话、需求查询、AG-UI 流式问答做端到端验证。
- **[风险] 需求平台与工作流共享数据源后，乐观锁/幂等实现不再跨进程** → 复用既有 `McpPersistIdempotency` 与 `McpToolAuthorization`，保留版本校验与审批人校验的测试用例；单测需显式覆盖并发重复提交。
- **[取舍] 移除 A2A/AG-UI 跨服务协议端点** → 失去"任一侧框架可独立替换"的协议边界，换取显著简化的部署与排障；AG-UI 面向前端的流能力保留在 `/api/v1/agui`。

## Migration Plan

按可回滚批次推进，每批以 `mvn -q test` 与启动冒烟为验收：

1. 建立单体根 `pom.xml` 与 `src/` 骨架，`git mv` 迁移全部源码、测试与资源，先跑通编译与既有测试（此时暂保留旧组件，仅解决冲突）。
2. 合并启动入口、配置与日志、异常处理器、TraceIdFilter、限流过滤器，验收单进程 8080 启动与 `/actuator/health`。
3. 逐条切换四条跨进程链路为进程内调用，删除 A2A/MCP/HTTP 传输类与对应配置键，验收工作流与对话工具契约测试。
4. 统一路由与前端 API 基址，更新 `Dockerfile`、启停与冒烟脚本，执行 `bash scripts/e2e-smoke.sh` 与 `bash scripts/smoke-rdmp.sh`。
5. 更新 `README.md`、`docs/ARCHITECTURE.md`、`dev-standards` 及路径白名单，跑全量 `mvn -q test`、`mvn -q -DskipTests package` 与 `java -jar target/echannel-agent.jar` 冒烟。

**回滚**：改造前保留可运行的 git 提交基线；由于 `git mv` 保留文件历史，回滚可按提交整体恢复旧多模块结构，同时恢复旧前端代理与脚本。数据库与 Redis 结构未变，无需数据回滚。

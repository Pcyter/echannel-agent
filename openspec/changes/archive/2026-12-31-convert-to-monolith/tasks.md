# Tasks

## 1. 单模块骨架与源码迁移

- [ ] 1.1 将根 `pom.xml` 从 `packaging=pom` 的多模块聚合改为单体 `packaging=jar` 应用，合并去重全部外部依赖与插件，配置 `spring-boot-maven-plugin` 的 `mainClass=com.nxch.agent.app.AgentApplication`；验证 `mvn -q help:evaluate -Dexpression=project.packaging -q -DforceStdout` 输出 `jar` 且 `<modules>` 为空
- [ ] 1.2 以 `git mv` 将 7 个子模块的 `src/main/java`、`src/test/java`、`src/main/resources` 迁入根 `src/`，保持 `com.nxch.agent.{common,core,app,rdmp,graph,runtime}` 包路径不变并解决资源同名冲突；验证 `git status --short` 显示为重命名且根 `src/main/java/com/nxch/agent` 下六个包齐全
- [ ] 1.3 合并 7 个子模块 `pom.xml` 中的特有依赖与构建配置到根 `pom.xml`（含 `mybatis-flex`、`mysql-connector-j`、`agentscope-core`、`spring-ai-alibaba-graph-core`、`jackson-databind:2.21.8`、lombok `provided` 与 repackage excludes），删除 7 个子模块 `pom.xml` 与 `<modules>`；验证 `mvn -q -DskipTests compile` 通过且无 `com.nxch:echannel-agent-*` 内部坐标残留

## 2. 启动入口、配置、日志与横切件合并

- [ ] 2.1 收敛 `AgentApplication` 为唯一 `@SpringBootApplication(scanBasePackages="com.nxch.agent")` + `@ConfigurationPropertiesScan("com.nxch.agent")`，删除 `RuntimeApplication` 扫描排除项及 `RdmpApplication`、`GatewayApplication`、`GraphApplication`、`RuntimeApplication`；验证 `mvn -q test -Dtest=AgentApplicationTests` 通过且全仓仅一个 `@SpringBootApplication`
- [ ] 2.2 按 `design.md` D3 合并 5 份 `application.yml`：端口 8080、统一 `spring.config.import`（`logging.yml`、`redis.yml`、`datasource.yml`）、`spring.jackson`、`mybatis-flex`、`graph.checkpoint`、`agent.rate-limit.*`，保留 `application-{prod,agnes,newland}.yml`；验证 `--spring.profiles.active=newland` 与 `prod` 启动无配置绑定错误，`/actuator/health` 返回 UP
- [ ] 2.3 合并 3 份 `logback-spring.xml` 为唯一薄壳（`LOG_FILE_BASE=echannel-agent`、默认端口 8080），保留 `config/logback-common.xml` 与 `%mask` 脱敏；验证启动日志 `%mask` 对 INFO 级手机号脱敏生效且全仓仅一份 `logback-spring.xml`
- [ ] 2.4 合并两份 `GlobalExceptionHandler` 为唯一 `@RestControllerAdvice`，按路径前缀保留需求域 `1006`/`1001`/`BizException` 码表与对话域 `400`/`403`/`404`/`503` 语义；补充或调整异常映射单测覆盖两类域的校验失败与 404；验证 `mvn -q test` 相关异常测试通过且启动无 `Ambiguous @ExceptionHandler`
- [ ] 2.5 合并两份 `TraceIdFilter` 为唯一 `OncePerRequestFilter`（`HIGHEST_PRECEDENCE`），统一 `X-Trace-Id`/`X-User-Id`/`X-Task-Id` 处理、MDC 写入与 `finally` 清理；验证全仓仅一份 `TraceIdFilter` 且现有 trace 相关单测通过

## 3. 统一路由、入口限流与前端适配

- [ ] 3.1 按 `design.md` D4 统一业务路由到 `/api/v1/**`，将 AG-UI 入口迁至 `/api/v1/agui`，删除旧网关前缀路径；验证 `mvn -q test -Dtest='*ControllerTest,*RuntimeEndpointTest,AguiRuntimeEndpointTest'` 通过且旧 `/api/{agent,rdmp,graph,runtime}` 前缀返回 404
- [ ] 3.2 将网关令牌桶迁为单体入口 `RateLimitFilter`，配置键改为 `agent.rate-limit.*`，作用路径为 `/api/v1/chat`、`/api/v1/chat/stream`、`/api/v1/agui`、`/api/v1/workflows/**`，输出 `monolith.rate-limit.rejected(.summary)` 与 HTTP 429 / `code=4290`；迁移并新增限流单测覆盖阈值内、超限 429、需求与运维接口豁免及每秒闸门；验证 `mvn -q test -Dtest='*RateLimit*'` 通过
- [ ] 3.3 更新 `echannel-agent-web`：Vite `/api` 代理直连单体端口，`src/api/{client,rdmp,graph,graphWorkflow,agui}.ts` 基址改为 `/api/v1/**`；验证前端 `npm run build` 通过且全局搜索无旧 `/api/{agent,rdmp,graph,runtime}` 前缀残留
- [ ] 3.4 按 `monolith-unified-api` 更新前端与接口契约测试（`web-request-timeout` 429 呈现、AG-UI 流式入口），验证控制台实际发起对话、需求查询与 AG-UI 流式问答均命中单体端口且无 404/CORS 失败

## 4. 进程内协作：app→runtime 与 runtime→rdmp

- [ ] 4.1 删除 `A2aAgentRuntime`、`A2aClientConfig` 与 `agent.runtime.mode=a2a` 分支，`ChatTurnOrchestrator` 直接注入进程内 `AgentRuntime` 实现（保留 `GuardedModelGateway` 出网守门）；迁移 `A2aAgentRuntimeTest`、`A2aAgentRuntimeWireTest`、`ChatTurnOrchestratorTest` 为进程内契约测试；验证 `mvn -q test -Dtest='*OrchestratorTest,*Dialogue*Test'` 通过且不产生 8082 出站调用
- [ ] 4.2 将 `RdmpClient` 从 `RestClient` 改为进程内 RDMP 服务适配器，复用 `RdmpDtos` 与 `ToolException` 的 `RDMP code=NNNN` 语义，删除 `RdmpProperties` 与 `agent.rdmp.*` URL 配置；更新 `RdmpClientTest` 与需求对话工具测试覆盖重复编码 `1004`、授权拒绝与证据链；验证 `mvn -q test -Dtest='RdmpClientTest,Requirement*ToolTest'` 通过

## 5. 进程内协作：graph→runtime 与 graph→rdmp

- [ ] 5.1 新增进程内 `RequirementAnalysisDelegator` 实现，按 `workflowId` 派生确定性任务/会话标识，以空写授权调用运行时只读分析并返回结构化产物；删除 `A2aGraphEndpoint`、`A2aRuntimeEndpoint`、`A2aRequirementAnalysisDelegator`、`A2aTaskStore`、`GraphA2aClientConfig`、`GraphA2aProperties` 与 `core.a2a`/`core.agui` 协议类；迁移相关单测覆盖重复调用不重复分析、分析失败可读且不污染流程；验证 `mvn -q test -Dtest='*DelegatorTest,*Graph*Test'` 通过
- [ ] 5.2 新增进程内 `RequirementWorkflowTools` 实现，直接调用 RDMP 服务层并复用 `McpToolAuthorization`、`McpPersistIdempotency` 与 `RequirementWorkflowToolService` 的校验；删除 `RdmpRequirementWorkflowTools`、桩 `LocalRequirementWorkflowTools`、`agent.workflow-tools.*` HTTP 配置与 MCP server starter；迁移 `RequirementApprovalGraphTest`、`RequirementWorkflowControllerTest` 与工具测试覆盖版本乐观锁、审批人身份不匹配、重复落库/流转幂等与 `submit-review`；验证 `mvn -q test -Dtest='*Workflow*Test,*Requirement*Tool*Test'` 通过

## 6. 退役组件与依赖清理

- [ ] 6.1 删除 `spring-cloud-dependencies`、`spring-cloud-starter-gateway-server-webmvc`、`spring-ai-starter-mcp-server-webmvc` 与 AgentScope A2A/AG-UI starter，清理 `rdmp.mcp` 与 `gateway` 中仅服务传输的代码，保留被进程内实现复用的授权/幂等类；验证 `mvn -q dependency:tree` 无上述坐标且 `mvn -q -DskipTests package` 通过
- [ ] 6.2 全局收敛配置键与日志事件名（删除 `agent.a2a.*`、`agent.runtime.mode`、`agent.workflow-tools.*`、`agent.rdmp.*`、`gateway.rate-limit.*` 的 HTTP 语义；统一 `agent.rate-limit.*` 与 `monolith.rate-limit.*`），验证全仓 `grep` 无旧配置键与旧事件名残留

## 7. 构建、部署与运维脚本

- [ ] 7.1 更新 `Dockerfile` 为单模块构建与 `COPY --from=build /build/target/echannel-agent.jar app.jar`、`EXPOSE 8080`；验证 `docker build` 可达最终镜像（若本机无 Docker，以等效 `mvn -q -DskipTests package` + `java -jar target/echannel-agent.jar` 冒烟替代并记录环境限制）
- [ ] 7.2 更新 `scripts/demo-up.sh`、`scripts/demo-up.ps1`、`scripts/run-local.sh` 为单进程 8080（可选 `--web` 起前端 5173），简化 PID 文件与端口探活；验证 `scripts/demo-up.sh up --no-build` 后仅 8080 监听且 `down` 干净退出
- [ ] 7.3 更新 `scripts/e2e-smoke.sh`、`scripts/e2e-smoke.ps1`、`scripts/smoke-rdmp.sh` 的默认 `AGENT_BASE` 与路径为统一 `/api/v1/**`，补充 AG-UI 与限流断言；验证 `bash scripts/e2e-smoke.sh` 与 `bash scripts/smoke-rdmp.sh` 全绿

## 8. 文档、规约与全量集成验收

- [ ] 8.1 按 `design.md` 更新 `docs/ARCHITECTURE.md`（单体拓扑、模块/包职责、配置与启动命令）、`docs/项目运行测试方案.md` 与 `README.md` 的运行/接口/未实现清单；验证文档中无五进程、8081/8082/8084/8085、网关前缀的当前态描述
- [ ] 8.2 按 `dev-standards` 增量更新 `.claude/skills/dev-standards/SKILL.md`（包分层、共享件、dto、唯一信封/TraceIdFilter、B1 与示例改写、版本递增与变更日志），并同步 `.ai-collab/contracts/path-whitelist.json` 与 `.idea/*.xml`；验证条款示例与当前代码库可核对且无指向已删除模块的引用
- [ ] 8.3 执行全量验收 `mvn -q clean test`、`mvn -q -DskipTests package`、`java -jar target/echannel-agent.jar`、`bash scripts/e2e-smoke.sh` 与前端 `npm run build`；验证仅一个服务进程、一条 `service.started`、统一 `/api/v1/**` 全部功能可用且所有检查退出码为 0

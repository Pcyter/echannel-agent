# Tasks

## 1. 限流能力下沉与 gateway 模块删除

- [x] 1.1 将 `GatewayProps`（`gateway.rate-limit.*` 绑定）与 `RateLimitFilter.TokenBucket` 复制到 `echannel-agent-app/src/main/java/com/nxch/agent/app/monolith/`（包名改 `com.nxch.agent.app.monolith`，配置键名不变）；`MonolithEntryFilter` 改用新位置；验证：`MonolithEntryFilterTest` 改 import 后通过
- [x] 1.2 删除 `echannel-agent-gateway` 整目录与根 `pom.xml` 的 module 条目、dependencyManagement 条目；从 `echannel-agent-app/pom.xml` 移除 gateway 依赖与 `spring-cloud-starter-gateway` 等 exclusions；验证：`mvn -q -DskipTests compile` 通过，仓库内无 `echannel-agent-gateway` 引用
- [x] 1.3 删除 gateway 模块全部测试与 `GatewayCorsConfig`、`GatewayRouteResolver`、`TraceHeaderFilter`、`RouteLogFilter`、独立 `RateLimitFilter` 及其测试；验证：测试套件无对已删类的引用

## 2. 独立启动类与可执行包删除

- [x] 2.1 删除 `RuntimeApplication`、`GraphApplication`、`RdmpApplication` 及各自模块的 `@SpringBootApplication` 相关配置；验证：全仓 `@SpringBootApplication` 仅剩 app 组装入口
- [x] 2.2 各模块 pom 移除 `<classifier>exec</classifier>` 与 exec 可执行打包配置，回归普通 jar；验证：`mvn -q -DskipTests package` 无 `*-exec.jar` 产物
- [x] 2.3 删除各模块独立 `application.yml` 根配置与 `logback-spring.xml`（日志走 common `config/logging.yml`）；从 `AgentApplication` 组件扫描移除 4 个 `*Application` 排除项；验证：`local`/`newland` 启动日志方框与脱敏行为不变
- [x] 2.4 `MonolithContextIntegrationTest` 等上下文测试适配（无重复扫描/无缺失 Bean）；验证：`mvn -q test` 全部通过

## 3. 回退链路删除与配置合并

- [x] 3.1 删除 `MonolithHttpFallbackConfig` 与 `agent.monolith.inprocess` 键，`InProcess*` 组件改为无条件装配；`HttpRdmpClient`/`HttpJsonRpcA2aClient` 保留为不注册 Spring Bean 的普通库实现（供测试/二次开发直接构造），删除两个 HTTP 客户端 `@Configuration`；验证：上下文启动测试通过，进程内调用行为不变
- [x] 3.2 删除 `agent.runtime.standalone`/`agent.graph.standalone`/`agent.rdmp.standalone` 键与全部条件装配：删除 rdmp 独立 `CorsConfig`/`TraceIdFilter`，`runtime` 的 `TraceIdFilter` 保留为普通 `@Component`（其 header 常量被控制器复用）；验证：全仓无 standalone 键，`local` 启动与上下文测试通过
- [x] 3.3 合并各模块 `config/<module>.yml` 静态键入 `echannel-agent-app/src/main/resources/application.yml`，精简 `spring.config.import` 清单；验证：`local`/`newland` 启动解析结果（provider、数据源、端口、限流、检查点目录）与合并前一致，聚合 classpath 无多份根 `application.yml`

## 4. 文档与脚本同步

- [x] 4.1 更新 `README.md`：模块结构表去掉独立回退端口列与 `*-exec.jar` 描述；「启动」章节改单可执行包；删除独立启动回退说明；版本说明追加 `slim v1.1`（交付：删 gateway 模块、删独立启动类与 exec 包、删 HTTP 回退链路、配置合并、文档收敛；不含：不恢复多进程形态、AgentCard 与限流语义不变）
- [x] 4.2 更新 `docs/ARCHITECTURE.md` 与根 `spec.md`：拓扑、模块表、端口表改单进程口径，删除「多进程/多端口现行结论」（历史记录不回改）；同步更新 `Dockerfile`（移除已删 gateway 模块的 COPY）与前端出口注释；为 `monolith-runtime`/`ops-observability`/`dev-standards` 主规格补充 MODIFIED 增量
- [x] 4.3 精简 `scripts/demo-up.ps1/.sh`：移除独立启动/多进程参数分支与提示，保留 `-WithWeb`、`-Agui`、`-Profile`、`-SkipBuild`、`-Stop`；验证：脚本默认路径仅启动单体单进程

## 5. 验证

- [x] 5.1 `mvn -q test` 全模块通过（`AGNES_API_KEY` 未设置时跳过 1 个外部实时通道用例；共 457 例，0 失败 0 错误，app 64 例含上下文与入口过滤测试）；确认被删测试已移除、`MonolithEntryFilterTest`/上下文测试已改包引用
- [x] 5.2 `local` profile 实机：仅 8080 监听、`/actuator/health` UP（db UP）、四类旧前缀可达（agent 200 / rdmp 200 / graph 200 / runtime 200，未知前缀 404）、120 并发突发出现 429 且响应含 `code=4290` 与一致 traceId、单条 `service.started name=echannel-agent port=8080`、`gateway.route upstream=inprocess://*`、`X-Trace-Id` 响应头与日志 MDC 贯通
- [x] 5.3 `openspec validate slim-down-monolith --strict` 通过；确认仓库无 `echannel-agent-gateway` 模块、`clean package` 后无 `*-exec` 产物、全仓仅 `AgentApplication` 一个 `@SpringBootApplication`（归档/历史文档除外）；历史规格中的旧形态条款已通过本 change 的 MODIFIED 增量在归档时同步

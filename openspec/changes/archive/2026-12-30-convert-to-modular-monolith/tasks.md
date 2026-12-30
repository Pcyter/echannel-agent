# Tasks

## 1. 构建与单体装配

- [x] 1.1 为 `graph`、`rdmp`、`gateway` 的 `spring-boot-maven-plugin` 配置 `<classifier>exec</classifier>`（与 `runtime` 一致），重新 `mvn -q -DskipTests package`；验证：主 artifact 为普通 jar（可被依赖），对应 `*-exec.jar` 为可执行包
- [x] 1.2 在 `echannel-agent-app/pom.xml` 增加 `echannel-agent-graph`、`echannel-agent-rdmp`、`echannel-agent-gateway` 依赖并保持打包 finalName `echannel-agent.jar`；验证：`mvn -q -DskipTests compile` 通过，`mvn dependency:tree` 无循环依赖
- [x] 1.3 在 `AgentApplication` 的组件扫描中排除 `RuntimeApplication`、`GraphApplication`、`RdmpApplication`、`GatewayApplication`；验证：新增或更新 `app` 模块 `@SpringBootTest` 上下文启动测试（随机端口）通过，不出现重复自动配置/重复扫描
- [x] 1.4 合并前扫描全部同名 Bean、同路径 Controller 映射与 `@ConfigurationProperties` 清单（`GlobalExceptionHandler`、`TraceIdFilter`、`CorsConfig` 等），按 design D4 处理（重命名、`basePackages` 限定或显式 Bean 名）；验证：单体上下文启动成功，且 app 与 rdmp 异常处理回归测试分别保持既有状态码/文案
- [x] 1.5 把 `runtime`/`graph`/`rdmp`/`gateway` 的根 `application.yml`（含 `graph/application-local.yml`）迁为 `config/<module>.yml` 专属配置，在 `app` 的 `application.yml` 显式 `spring.config.import` 合并 `graph.checkpoint.*`、`agent.workflow-tools.*`（单体默认 `inprocess`）、`agent.a2a.*`、`agent.decomposition.*`、`gateway.rate-limit.*`、`spring.datasource`、`spring.jackson`、`mybatis-flex`、`management.*`、`logging.level`；各模块独立启动改为导入自身专属配置；验证：`local`/`newland` 启动解析结果正确（provider、数据源、端口、限流、检查点目录）且聚合 classpath 不再存在多份根 `application.yml`
- [x] 1.6 新增 `agent.monolith.public-base-url`（默认 `http://localhost:8080`）并接入协议端点的 AgentCard 地址拼装，保留 `agent.a2a.base-url` 给独立启动；设置单体默认 `server.port: 8080`、`spring.application.name: echannel-agent`；验证：单体启动报告为一条 `service.started name=echannel-agent port=8080`，独立启动仍按原服务名与端口输出

## 2. 单体统一入口与协议端点

- [x] 2.1 实现单体入口路由过滤链：`/api/agent/**`、`/api/rdmp/**` 剥两段后分发，`/api/graph/**`（除协议端点）剥两段后分发，`/api/runtime/**` 重写到 `/runtime/**`，`/api/graph/a2a`、`/api/graph/.well-known/agent-card.json` 重写到 `/graph/**`；未匹配 `/api/**` 返回 404 并产生 `gateway.route.miss`；`X-User-Id`/`X-Trace-Id` 原样贯通；验证：路由过滤器单元测试覆盖四前缀、未命中与头透传
- [x] 2.2 给 `A2aRuntimeEndpoint`、`AguiRuntimeEndpoint` 增加 `/runtime` 路径前缀，给 `A2aGraphEndpoint` 增加 `/graph` 路径前缀；更新 `A2aRuntimeEndpointTest`、`A2aGraphEndpointTest` 与相关 controller 测试；验证：单进程中 `/api/runtime/.well-known/agent-card.json`、`/api/runtime/a2a`、`/api/runtime/agui`、`/api/graph/.well-known/agent-card.json`、`/api/graph/a2a` 均可访问且 AgentCard 地址为单体前缀地址，无同路径双注册
- [x] 2.3 在单体入口实现限流与路由日志：三前缀共用一个令牌桶、`/api/rdmp/**` 与 `/actuator/health` 豁免、结构化 429、`gateway.rate-limit.rejected`（含每秒闸门）、`gateway.route`（单体 `upstream=inprocess://<route>`，按状态分级）；验证：限流/日志单元测试覆盖阈值恢复、同桶、豁免、拒绝不产生 `gateway.route`、未命中日志
- [x] 2.4 补充单体入口集成测试（`MockMvc` 或随机端口 `@SpringBootTest`）串起前缀分发、限流 429、404 与日志字段；验证：测试通过且 `traceId` 在响应头、响应体与日志中一致

## 3. 模块间进程内调用

- [x] 3.1 将 `runtime` 的 `RdmpClient` 抽象为接口并保留 HTTP 实现（独立启动/回退用）；在 `app` 装配进程内实现，调用 `rdmp` 服务层的创建、流转、详情与分页能力，保留 `ToolException` 错误码/文案与「需求平台暂时不可用」口径、`X-User-Id` 语义与 traceId 传递；验证：单测以 `rdmp` 服务 mock 验证成功与错误分支，以及无 8084 监听时创建/审批/查询成功的集成测试
- [x] 3.2 为 `graph` 的 `RequirementWorkflowTools` 增加进程内实现（`agent.workflow-tools.mode=inprocess`，由 `app` 装配），复用 `rdmp` 服务层，保持 `after-persist=submit-review`、既有需求预检/流转、版本乐观锁、审批人软约束与错误语义；验证：`RequirementApprovalGraphTest` 等测试更新并通过，无 8084 监听时新建与既有评审两条链路均成功
- [x] 3.3 在 `app` 装配进程内 `A2aClient` 实现供 `graph` 分析委托使用，复用 runtime 的 A2A 任务登记/去重/GetTask/只读分析解析与元数据逻辑；保留 `delegate-enabled=false` 回退与超时/产物解析失败的可读失败分支；验证：`A2aRequirementAnalysisDelegator` 相关测试通过，无 8082 监听时委托分析成功且重复委托复用同一任务
- [x] 3.4 确认单体中 `app` 的 `agent.runtime.mode` 默认 `embedded` 生效，`a2a` 模式不依赖 8082；新增 `agent.monolith.inprocess`（默认 `true`）开关，`false` 时回退原有 HTTP 实现；验证：开关两种取值的上下文测试/集成测试通过
- [x] 3.5 进程内调用与 HTTP 形态一致性回归：创建需求、提交评审、审批/驳回、既有需求流转、分析委托产物的状态码/错误码/历史记录/数据库写入一致；验证：相关集成测试通过（MySQL 不可用时用 mock 服务层覆盖并记录限制）

## 4. 脚本、容器与文档

- [x] 4.1 改造 `scripts/demo-up.ps1` 与 `scripts/demo-up.sh`：默认仅启动 `echannel-agent-app/target/echannel-agent.jar`（8080）与可选前端，更新端口占用检查、日志文件、停止逻辑与汇总输出；保留 `-WithWeb`、`-Agui`、`-Profile`、`-SkipBuild`、`-Stop`，`-Embedded` 作为兼容提示；验证：本机执行默认启动后仅 8080 有后端监听且脚本正常退出 0
- [x] 4.2 更新 `Dockerfile`：补全所有模块 `pom.xml` 复制，`EXPOSE 8080`，入口保持运行 app 可执行包；验证：`mvn -q -DskipTests package` 产物与 Dockerfile 路径一致，若环境可构建镜像则确认容器仅 8080 暴露
- [x] 4.3 更新冒烟脚本：`e2e-smoke.ps1`/`e2e-smoke.sh` 基址默认改为 `http://localhost:8080/api/agent`，`smoke-rdmp.sh` 基址默认改为 `http://localhost:8080/api/rdmp`，断言内容随前缀路径适配；验证：`local` 单进程启动后两个冒烟脚本通过
- [x] 4.4 验证前端无需改动：`echannel-agent-web` 的 `npm run typecheck` 与 `npm run build` 通过，`vite.config.ts` 仍代理 `http://localhost:8080`，AG-UI 路径 `/api/runtime/agui` 在单体下可达；如有必要仅更新前端说明文字
- [x] 4.5 更新 `README.md`：模块结构表标注 `app` 单体组装根/单进程/8080；内网演示改为单进程启动；启动章节改为单可执行包 + profile 示例并保留独立启动回退说明；健康检查/接口/对话调用链/Graph 边界/Gateway 路由等章节改为单体口径；在「版本说明」章节 `### graph-v1.0` 之前新增 `### monolith v1.0`（交付：单进程单 jar、旧前缀统一入口、进程内调用、兼容边界与不包含项），链接既有章节不复制细节；验证：逐条检索章节锚点可命中，既有 `graph-v1.0` 条目保留，版本说明位于 `## 模块结构` 之前
- [x] 4.6 同步 `docs/ARCHITECTURE.md` 与 `spec.md` 中受影响的拓扑、模块表、端口与跨进程调用描述；验证：文档中不再存在「默认五进程/五端口启动」等与单体冲突的现行结论（历史记录与归档记录不回改）

## 5. 集成验证

- [x] 5.1 执行 `mvn -q test`，全部模块测试通过；确认现有依赖旧端口/旧协议根路径的测试已同步更新
- [x] 5.2 以 `local` profile 启动单进程实机验证：仅 8080 后端监听；`/actuator/health` UP；四类旧前缀（含 chat、requirements、workflow diagram、agui）可达；A2A AgentCard/JSON-RPC 经前缀可达；触发限流返回 429；日志含单条 `service.started name=echannel-agent`、`gateway.route` 的 `inprocess://*` 目标与贯通 traceId
- [x] 5.3 独立启动回退验证：按原默认端口单独启动 `gateway` 与 `app`（或单个服务）仍可用，且不与单体默认端口/配置冲突
- [x] 5.4 执行 `openspec validate convert-to-modular-monolith --strict` 通过；核对 `README.md` 中 `monolith v1.0` 版本说明和 `openspec/changes/convert-to-modular-monolith/` 产物路径存在

## Workflow follow-up

- 按项目评审要求完成评审后归档本次变更并同步主规格（`monolith-runtime` 新建，其余 5 个能力按 delta 更新）。
- 后续版本在 README「版本说明」章节按同一结构追加条目。

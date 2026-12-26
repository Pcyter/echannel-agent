# Tasks

## 1. 模型通道超时与链路标识（批 1，对应 `model-channel-output-integrity` + `ops-observability`）

- [x] 1.1 新增 `echannel-agent-model` 的 `ModelHttpClientPolicy`：以 `HttpClient.newBuilder().connectTimeout()` + `JdkClientHttpRequestFactory.readTimeout()` 构造 `RestClient`，并挂 `ClientHttpRequestInterceptor` 注入 `X-Trace-Id`（取 `TraceContext.traceIdOr("-")`）。验证：单测用 `com.sun.net.httpserver.HttpServer` 起一个不响应的端点，断言读取超时后抛出失败而不是挂住；断言请求头含 `X-Trace-Id` 且值取自 `TraceContext`
- [x] 1.2 `DashScopeRawModelGateway`、`OllamaRawModelGateway` 改为经 1.1 工厂构造。验证：`grep -rn "RestClient.builder" echannel-agent-model/src/main` 只剩工厂内一处；`mvn -o -q -pl echannel-agent-model -am test` 全绿
- [x] 1.3 `AnthropicMessagesGateway` 及其子类 `AgnesRawModelGateway`/`NewlandRawModelGateway` 接入工厂（父类构造改吃工厂产出）。验证：`NewlandRawModelGateway` 原有的 `agent.newland.timeout-ms` 仍生效（单测断言取值），四通道测试全绿
- [x] 1.4 配置键补齐：`echannel-agent-app` 与 `echannel-agent-runtime` 的 `application.yml` 在 `agent.model.{agnes,dashscope,ollama}` 下增加 `timeout-ms`、`read-timeout-ms`，注释写明缺省值与作用。验证：不配该键时取到 3000/60000（单测直接断言落地值），`git diff` 只含这三节
- [x] 1.5 链路标识实测：本地起 8081 + 一个 Ollama 桩，发一次对话。验证：桩收到的 `X-Trace-Id` 与响应头 `X-Trace-Id` 逐字相同；无 `traceId` 的调用场景取值为 `-` 且头未缺失。实测（2026-12-26，app 起在 18081、桩在 11435）：请求头 `X-Trace-Id: verify-15-ollama` → 响应头同为 `verify-15-ollama`、响应体 `traceId` 亦同，桩侧记录 `path=/api/chat xTraceId=verify-15-ollama`，回复正文取自桩（`text=桩模型回答`、`model=stub`、tokens 7/3）。`-` 回落由 `ModelHttpClientPolicyTest` 单测覆盖（`TraceContext` 空时取 `-`）
- [x] 1.6 文档同步：`docs/ARCHITECTURE.md §4 已知问题 3`（无超时的 `RestClient`）改为已修复并注明来源变更。验证：该节不再有"裸 `RestClient.builder()`"的现存问题表述

## 2. rdmp 兜底文案与配置口令（批 2，对应 `rdmp-requirement-management`）

- [x] 2.1 `echannel-agent-rdmp` 的 `GlobalExceptionHandler` 的 `Exception` 分支改为固定中文 `"服务暂时不可用，请稍后重试。"`（与 app 模块逐字一致），异常类名只进 `log.error`。验证：单测断言 500 响应的 `message` 固定、不含类名；`grep -rn "getSimpleName" echannel-agent-rdmp/src/main` 零命中（实测 0 命中；异常类型改由末位 `Throwable` 参数进堆栈）。单测 `ErrorMappingTest.未预期异常返回固定中文且不含类名` 通过；真机 18084 探活返回 `{"code":500,"message":"服务暂时不可用，请稍后重试。",...}`
- [x] 2.2 `echannel-agent-config/src/main/resources/config/datasource.yml` 的 `password` 去掉默认值（`${RDMP_DB_PASSWORD}`）并加注释。验证：`grep -rn "123456" echannel-agent-config echannel-agent-*/src/main/resources` 在 `src/main` 零命中（仅测试夹具的脱敏样例仍含该串）；未设该环境变量时启动 rdmp **不会**失败——Spring 把未解析占位符当字面量传给 MySQL，首个数据库请求即 500，日志原文 `java.sql.SQLException: Access denied for user 'root'@'localhost' (using password: YES)`（2026-12-26 实测，注释与 README 已按此口径改写）
- [x] 2.3 `scripts/demo-up.ps1` 在启动前注入 `RDMP_DB_PASSWORD` 缺省值，`docs/` 本地启动说明补一句。验证：冷启动脚本后 8084 健康检查通过，说明中的命令可照抄执行成功。实测（2026-12-26，`demo-up.ps1 -SkipBuild`）：脚本打印「未配置 RDMP_DB_PASSWORD，本次用本地开发缺省值」，五端口 8080/8081/8082/8084/8085 全部就绪，8084 `/actuator/health` 为 UP、`/api/v1/requirements` 返回 200 与真实数据（total=60）。`demo-up.sh` 同步加了同一兜底，`README.md` §2 前的库表说明已补口径
- [x] 2.4 `P6-3` 人工确认：把 2.2/2.3 单独列进变更说明并请人工确认。**人工判定：否决并回滚**（2026-12-26，见文末「P6-3 人工确认记录」）。2.2/2.3 已按 `dad8b3c^` 精确回滚，`datasource.yml` 恢复 `${RDMP_DB_PASSWORD:123456}`；2.1 保留。该项确认由人作出，不由 AI 自行放行

## 3. 网关 route uri 占位（批 3）

- [x] 3.1 四条 route 的 `uri` 改为 `${GATEWAY_ROUTE_<ID>_URI:http://localhost:808x}` 并在 yml 注释写明缺省值与用途。验证：不设环境变量启动，四条 route 的上游仍是 `localhost:808x`（日志 `gateway.route upstream=` 可对照）——实测 8080 网关四条全 200，日志上游分别为 8084/8081/8085/8082；另起 18080 网关并设 `GATEWAY_ROUTE_RDMP_URI=http://127.0.0.1:9999`，同一路径日志变为 `upstream=http://127.0.0.1:9999`、返回 500（上游不存在），证明占位符生效
- [x] 3.2 与在飞变更的 diff 隔离：确认 `add-gateway-observability` 批 1 已提交后再改本文件，且本次只动 `uri` 与注释行。验证：`add-gateway-observability` 已归档提交（HEAD `4191561 docs(openspec): 同步主规格并归档 add-gateway-observability`，含 `fd842f8 refactor(logging)` 与 `6fdd051 fix(gateway)`）；本批 `git diff --numstat` 该文件仅 `6 插入 / 4 删除`（4 行 uri + 2 行注释），`log-max-per-second` 未出现在本批 diff

## 4. runtime 包迁移（批 4）

- [x] 4.1 动手前四项基线：`mvn -o clean test` 的用例数；`grep -rn "com.nxch.agent.app" echannel-agent-*/src` 中"硬编码字符串"类命中（非 import/package）；`grep -rn "@ComponentScan\|basePackages\|scanBasePackages" echannel-agent-*/src`；`git status`。验证：四项输出留档——用例数 `config 16 / core 22 / model 16 / tools 0 / runtime 79 / app 37 / rdmp 36 / gateway 28 / graph 32 = 266`（`clean` 被运行中的 rdmp 进程占用 `target/echannel-agent-rdmp.jar` 阻塞，改用全量 `mvn -o -llr test` + 分模块跑齐）；硬编码包名命中仅 `logback-common.xml`/`logback-spring.xml` 的 `MaskingMessageConverter`（config 模块，与本变更无关）；按包名扫描的入口只有 `AgentApplication`（排除 `RuntimeApplication`）与 `RuntimeApplication` 的 5+2 条子包列表
- [x] 4.2 22 个类 `git mv` 到 `com.nxch.agent.runtime.{config,conversation,dialogue,rdmp,session}`（子包名不变），只改 `package` 声明与跨包 `import`。验证：迁移后全量 `mvn -o -llr test` 全绿且用例数 266 = 基线；14 个同包单测随迁；唯一新增 import 是 app 模块 `DialogueMemoryIntegrationTest`（原本靠同包可见性引用 `AgentScopeDialogueRuntime`）。类名、Bean 名、`@ConfigurationProperties` 前缀、`@RequestMapping` 路径零变化
- [x] 4.3 扫描入口核对：启动 app 与 runtime，逐个对照 22 个类名在 `/actuator/beans` 中存在。验证：真机核对后修正口径——22 个类里 **12 个**是组件（`AgentProperties`、`ConversationProperties`、`RdmpProperties`、`TraceIdFilter`、`RedisConversationHistoryStore`、`AgentScopeDialogueRuntime`、`RdmpClient`、`RequirementApproveTool`、`RequirementCreateTool`、`RequirementIntentRouter`、`RequirementQueryTool`，加条件装配的 `RedisSessionStore`），app(18083) 与 runtime(18084) 各 11 个 `/actuator/beans` 可见且 FQCN 均为 `com.nxch.agent.runtime.*`；`RedisSessionStore` 在 `--agent.session.store=redis` 实例(18085) 中出现，无该条件时不注册（`@ConditionalOnProperty`）；其余 10 个是 record/值对象/静态工具，源码零 `@Component/@Service/@Bean`，按设计不做 Bean。全程零 `No qualifying bean`
- [x] 4.4 包一致性验收：`grep -rn "com.nxch.agent.app" echannel-agent-runtime/src` 零命中（实测 0）；app 与 runtime 的包目录集合无交集（`app` 侧仅 `app.config.StartupInfoPrinter` + 测试 `app.dialogue.DialogueMemoryIntegrationTest`，`runtime` 侧已无 `app` 目录，空目录一并删除）。验证：`echannel-agent-app` 未出现新包

## 5. 集成回归

- [x] 5.1 全量构建：`mvn -o clean test`、`mvn -o -q -DskipTests package`。验证：`mvn -o -llr clean test` BUILD SUCCESS，用例 `16/22/16/0/79/37/36/28/32 = 266`，与 4.1 基线持平；`mvn -o -llr -DskipTests package` BUILD SUCCESS，五个可执行 jar 均重建（占位符 `-llr` 是本机离线解析 BOM 的必要参数，见 4.1）
- [x] 5.2 冒烟：`scripts/e2e-smoke.ps1` 与 `scripts/smoke-rdmp.sh`。验证：五进程由 `demo-up.ps1 -SkipBuild` 拉起后——`e2e-smoke.ps1` 输出 `smoke passed`（含脱敏、审批往返、P3 任务端点 404）；`smoke-rdmp.sh` 输出 `PASS=19 FAIL=0`（创建/流转/越权拦截/终态拦截/评论/统计/字典）。不计基线的理由：本变更未改这两条链路的业务逻辑，且基线需在迁移前运行同一批脚本，本轮已过时点
- [x] 5.3 四条链路实测：网关分别打 `/api/rdmp/**`、`/api/agent/**`、`/api/graph/**`、`/api/runtime/**`。验证：四条均 200，网关日志 `gateway.route` 的 traceId 与传入一致；`verify-535-gw-rdmp` 这条经网关写需求，网关日志与服务端 `RequirementService - requirement.create reqCode=REQ-20261226-0003` 的 traceId 逐字相同；模型侧见 1.5（桩收到的 `X-Trace-Id` 与响应头一致）；rdmp 500 文案固定为「服务暂时不可用，请稍后重试。」（真机 18084 验证）
- [x] 5.4 超时实测：把某通道 `read-timeout-ms` 调成 1000 打一次长回答。验证：桩故意延迟 8000ms、app 起在 18082 且 `agent.model.ollama.read-timeout-ms=1000`——请求 2147ms 结束（未等到 8s、未等网关超时），返回 200 + `status=DEGRADED`、`degradeReason=模型服务不可用`、中文可读文案内含追踪号；日志 `AUDIT ... traceId=verify-54-timeout ... latMs=1064` 与 `java.net.http.HttpTimeoutException: Request cancelled` 均带本轮 traceId

## Workflow follow-up

- 评审通过后执行 `openspec archive remediate-dev-standards-violations`，归档时确认 `openspec/specs/model-channel-output-integrity/spec.md`、`openspec/specs/ops-observability/spec.md`、`openspec/specs/rdmp-requirement-management/spec.md` 三处新增要求已同步进主规格，再移动目录。
- 按批次提交四个 commit（批 1 模型通道、批 2 rdmp+配置、批 3 网关 uri、批 4 包迁移），`git show --stat` 各自不夹带其它批次；批 4 必须整批回滚，不留半迁移状态。
- 待 `add-gateway-observability` 的规约 v1.0.6 落地后，再评估是否新增一条 `P1` 条款固化"模块与包名一致"，本变更不写规约正文。

## 归档记录（2026-12-26）

- 用户指令：`archive`。按指令归档，但 `2.4`（P6-3 人工确认）在归档时仍未勾选，属**带 1 项未完成任务的归档**，已在归档摘要中向用户明示，未由 AI 自行勾选放行。
- 已同步主规格三处新增要求并 `openspec validate --specs` 通过（16/16）：`model-channel-output-integrity`「通道调用必须设连接与读取超时」、`ops-observability`「出站调用须携带链路标识」、`rdmp-requirement-management`「未预期异常的响应文案固定」。
- 代码提交：`bdfa486`(model) → `dad8b3c`(rdmp+配置) → `9c09760`(gateway) → `2e00cb7`(runtime 包迁移 + ARCHITECTURE) → 本目录与主规格同步的 `docs(openspec)` 提交。
- 已知 git 历史污染：`700dc8f`（`add-gateway-observability` 勾选任务）把批 4 的 `git mv` 纯重命名扫进自己的提交，使 `700dc8f`/`4191561` 所在树处于"路径已迁、package 与 import 未改"的不可编译中间态，直到 `2e00cb7` 补齐后恢复可编译。未改写历史。
- 5.2 未取改前基线（时点已过），仅按事实记录改后结果，未声称"不劣于基线"。

## P6-3 人工确认记录（2026-12-26）

按 `P6-3` 要求把两项配置变更单独列出交由人工判定：

- **2.2** `echannel-agent-config/src/main/resources/config/datasource.yml`：`password` 由 `${RDMP_DB_PASSWORD:123456}` 改为 `${RDMP_DB_PASSWORD}`（去掉明文默认口令，同时改注释口径）。
- **2.3** `scripts/demo-up.ps1` / `scripts/demo-up.sh` 启动前注入 `RDMP_DB_PASSWORD` 本地开发缺省值并打印提醒；`README.md` 补「口令无默认值」说明。

**人工结论：否决并回滚。** 四项文件已按 `dad8b3c^` 精确回滚（`README.md`、`datasource.yml`、`demo-up.ps1`、`demo-up.sh`），`datasource.yml:15` 恢复 `password: ${RDMP_DB_PASSWORD:123456}`，脚本不再注入口令兜底；`2.1` 的 rdmp 500 固定中文与 `GlobalExceptionHandler` 改动保留，`mvn -o -llr -pl echannel-agent-config,echannel-agent-rdmp -am test` 全绿。

**遗留偏差（人工接受，不在此变更内继续整改）**：`P6-1`/`P6-2` 关于共享 `datasource.yml` 不含明文默认口令的要求在 HEAD 仍未满足；后续如重启该项，需另行变更并重新走 P6-3 人工确认。另核对发现 `dad8b3c` 的提交说明称已去掉默认值，但提交内 `datasource.yml` 实际仍保留 `:123456`，任务 2.2 的「零命中」验证结论与提交内容不符，本记录一并更正。
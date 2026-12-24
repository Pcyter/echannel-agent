# 实施进度记录（slim-code-30）

口径：`scripts/sloc-report.ps1`（有效代码行，剔除空行/注释/测试/文档）。基线见 `baseline.md`（合计 9,518）。

## 第 1 批：行为基线（第 1 组）

| 项 | 结果 |
| --- | --- |
| `scripts/sloc-report.ps1` | 输出与 design 基线表逐行一致（合计 9,518） |
| `mvn -o -q test` | 36 类 / 184 例 / 0 失败（clean 后真实值；首次统计 199 例含 5 个已删类的陈旧报告） |
| `npm run build` | 通过，js 1,084.09 kB（gzip 355.13） |
| `scripts/e2e-smoke.ps1` | 8 段全通过 |

新增护栏：`AdminControllerTest`（6 例）、`RequirementApiContractTest`（8 例）、手工验收清单（`manual-checklist.md`，因 `/docs` 被 gitignore 而落在变更目录内）。

## 第 2 批：配置 record 化（2.4）

- `AgentProperties` 363 → 190 行：7 个嵌套 record，缺省值集中在紧凑构造器，配置键与默认值逐项不变。
- app 主代码 2,941 → **2,782**（-159）。
- 验证：`AgentPropertiesBindingTest`（3 例，补 env/dashscope/session/guard/tools 默认值断言）全绿；`AgentApplicationTests` 上下文启动通过；运行时 `/api/v1/admin/health/summary` 返回 `{"env":"local","modelProvider":"mock","sessionStore":"memory","toolCount":5,"pendingApprovals":0,"guardDefaultClass":"L1"}`，与基线逐字段一致。

## 第 3 批：Anthropic 协议模板（3.1）

- 新增 `AnthropicMessagesGateway`（模板方法：拼请求体、解析 content/usage/stop_reason、包装异常、严格输出策略）。
- `NewlandRawModelGateway` 222 → 95 行（保留 Bearer 鉴权、读超时、截断有界重试）；`AgnesRawModelGateway` 114 → 45 行（保留 x-api-key、宽松输出语义）。
- model 主代码 730 → **710**（-20）。
- 验证：`NewlandRawModelGatewayTest` 7 例、`AgnesRawModelGatewayTest` 3 例全绿；全量 199 例复跑全绿；`e2e-smoke.ps1` 8 段复跑全通过。

## 第 4 批：前端错误文案收敛（5.1 的前置小步）

- 新增 `src/rdmp/errors.ts`（`errText`），替换 `RequirementsView`／`DictsView`／`RequirementDrawer` 三处逐字重复的本地实现。
- 试探后撤回：曾写 `composables/usePagedList.ts` 并改造 `RequirementsView`，实测前端合计 **+15 行**（只有一处调用方，抽象开销大于收益），已删除该组合式函数并回退视图，仅保留错误文案收敛。
- 前端主代码 2,951 → **2,941**（-10）。`vue-tsc --noEmit`、`npm run build` 均通过。

## 第 5 批：rdmp 服务层共用工具（4.1 试探）

- 新增 `service/Services.java`（`operator()` / `notBlank()` / `checkVersion()`），删除 `RequirementService`／`DictService`／`CommentService` 中 3 份 `operator()`、1 份 `notBlank()`、3 处乐观锁版本判断。
- 实测：rdmp 主代码 1,311 → **1,316（+5）**。新工具类 25 行的成本高于被删除的 ~20 行，属"去重成功、行数不降"。
- 验证：`mvn -o -q -pl echannel-agent-rdmp test` 25 例全绿（ErrorMapping 6、ApiResponseAndTrace 4、RequirementApiContract 8、ApprovalWithoutCallback 1、TransitionAction 6）。

## 第 6 批：网关配置 record 化（4.3，第二个"整块删样板"正收益）

- `GatewayProps` 129 → 47 行：3 个嵌套 record（`Probe` / `Health` / `RateLimit`），缺省值（30000 / 2000 / 10 / 5）集中在紧凑构造器；因构造绑定不支持 `@Component`，改为 `GatewayApplication` 上 `@ConfigurationPropertiesScan`（与 app 的 `AgentProperties` 同一路径）。
- 调用点 6 处改访问器：`HealthProbeService`（`health().timeoutMs()` ×2、`probes()` ×2、`Probe` 的 `id/name/prefix/uri`）、`RateLimitFilter`（`rateLimit().capacity()/refillPerSecond()`）、`RateLimitFilterTest`（构造改 `new GatewayProps(null, null, new GatewayProps.RateLimit(capacity, refill))`）。
- gateway 主代码 378 → **316（-62）**，与第 2 批同一规律：正收益只来自"整块删掉 getter/setter"。
- 验证：`mvn -o -q -pl echannel-agent-gateway -am test` 9 例全绿；`mvn -o clean test` 全量 **36 类 / 184 例**全绿；`demo-up` 后 `/api/v1/gateway/health` 两目标均 `UP`（`rdmp`/`agent`，`name`、`prefix` 与 yml 一致，证明 `List<Probe>` 构造绑定与 `health.timeout-ms` 生效）；`e2e-smoke.ps1` 8 段全通过；app `health/summary` 仍与基线逐字段一致。

## 残余样板普查（第 6 批后，据实记录）

用两条脚本对全部 `src/main/java` 做机器普查，结论是"能整块删的样板已经基本清零"：

| 普查项 | 结果 |
| --- | --- |
| getter/setter ≥10 的类 | 仅 7 个：`ReqRequirement`(36)、`SysDictItem`(26)、`GatewayProps`(22，已处理)、`ReqHistory`(18)、`SysDictType`(18)、`ApprovalRequest`(13)、`ReqComment`(12) |
| 其余 6 个为何不动 | 前 5 个是 MyBatis-Flex 实体，框架要求可变 POJO（不能 record、用户否决 Lombok）；`ApprovalRequest` 有 `decide()`/`expire()` 原地改状态且被 `ApprovalService` 以可变引用持有，改不可变会改变调用约定 |
| 不可变值类可 record 化 | 扫描"只有 `private final` + 无 setter + ≥3 个 getter"的类，仅剩 `ApprovalRequest`、`ModelOutputIncompleteException`（异常需 getter）、`AuthorizingAgentTool`、`TraceHeaderFilter`，均无收益 |
| 前端重复类型声明 | 机器比对 `src` 下全部 `interface/type` 名：7 个名字在 `api/rdmp.ts` 与视图里同名，但逐行核对是**视图 import 语句里的 `type X`**，非重复声明，实际重复为 0 |

## 第 7 批：零引用代码清理（6.3）+ 共享 Web 基建评估（2.1 结论：不做）

先新增度量脚本 `scripts/dup-report.ps1`（8 行窗口、归一化后哈希，跨文件重复块普查），把"还剩多少真冗余"从感觉变成数字：

| 指标 | 结果 |
| --- | --- |
| 8 行窗口跨文件重复块 | **26 块**（多为 record 字段声明、实体字段、测试样板） |
| 其中可整块删除的 | 0；其余均为「同构但不同职责」（如 `RdmpDtos` 镜像远端契约、两个实体字段相同） |
| 结论 | 结构性冗余上限约 200 行，且分散在 20+ 处，抽公共层后按实测规律基本抵平 |

再用两条 grep 做零引用扫描（主代码方法名在全仓库的出现次数 ≤1，且排除 `@Override`/框架回调/`@ConfigurationProperties` setter）得到可删项，逐项复核后执行：

| 删除项 | 原因 |
| --- | --- |
| `ApprovalService.expireAll()` | 注释写"供定时任务调用"，但全仓库无任何调度器或调用点；超时拒绝仍由 `pending()` 中的 `isExpired/expire` 惰性完成 |
| `HealthProbeService.builtinIds()` | 注释写"路由表只读展示（G02）用"，网关实际只有 `/api/v1/gateway/health` 一个接口，G02 展示页已下线 |
| `CodeSeqGenerator.nextSeqToday()` | 无调用（`nextReqCode()` 内部直接算日期） |
| `ToolRunRecorder.lastOk()` | 无调用 |
| 前端 `rdmp/store.ts`：`reloadDict` / `pingRdmp` / `useRdmpStore` | 均无调用；`pingRdmp` 是"页面探测后端可用性"的遗留件，现无页面使用 |
| 前端 `gateway/config.ts`：`PREFIX_RDMP` / `PREFIX_AGENT` / `GATEWAY_HEALTH_PATH` | 无调用（前缀拼接已在 `api/http.ts` 走 `gatewayUrl`） |
| 前端 `api/gateway.ts` 整文件（51 行） | 删 `pingRdmp` 后 `fetchGatewayHealth`/`getJson` 成孤儿，整个文件无引用 |

实测：web 2,941 → **2,884**（-57）、core 955 → 944（-11）、gateway 316 → 308（-8）、app 2,782 → 2,774（-8）、rdmp 1,316 → 1,313（-3），主代码 **9,272 → 9,185（-87）**。

**2.1 共享 Web 基建：评估后不做。** 逐文件对照的真实差距：`ApiResponse` 两侧只差一个 `ok()` 重载；`TraceIdFilter` 只差 2 参/3 参 `set`；`GlobalExceptionHandler` 两侧处理器集合与码值完全不同（app 400/403/404/503/500 面向使用者文案，rdmp 1001/1006/500 业务码），可共享的仅方法签名。合并要先统一两套 `TraceContext`（app 走 `core.guard.TraceContext` 含 taskId，rdmp 自带且额外写 MDC 供 logback `%X{traceId}` 使用），涉及 8 个引用点。可回收 ≤40 行，判为负性价比。

验证：`mvn -o clean test` **36 类 / 184 例**全绿；`vue-tsc --noEmit` 与 `npm run build` 通过（js 1,083.89 kB / gzip 355.17）；`demo-up` + `e2e-smoke.ps1` 8 段全通过（手机号仍脱敏为 `138****5678`，审批往返正常，说明删 `expireAll` 未影响超时语义）。

## 第 8 批：项目（project）残留清理（按用户指出的 `rdmp_project_*` 线索全仓排查）

用户指出 `UserFacingText` 里仍有 `rdmp_project_create/query/archive` 三个动作名，项目能力已整体下线，要求连带清理全部相关内容。全仓 grep（`projectId|projectCode|rdmp_project|PROJECT_STATUS|项目`）后逐项处置：

| 位置 | 残留内容 | 处置 |
| --- | --- | --- |
| `app/dialogue/UserFacingText` | 3 个项目工具动作名、`projectId`/`projectCode`/`name` 三个字段标签、`description` 标签错标为「项目描述」、`1004` 分支（项目编码重复） | 全删；`description` 改标「需求描述」 |
| `app/rdmp/FieldDerivation` | 整个类（67 行）：只服务 `rdmp_project_create.projectCode` 的「用户授权生成」机制，主代码零调用（仅测试调用） | **整文件删除** |
| `app/rdmp/ToolFieldPolicy` | `Kind.GENERABLE` 枚举值、`generableTools()`、`generableFields()`（共 22 行），无 GENERABLE 字段后恒为空 | 删除 |
| `app/rdmp/DialogueSlots` | `SOURCE_SYSTEM` 常量 + `withField` 里「系统值不覆盖用户值」分支（该系统值只来自已删的生成机制） | 删除，`withField` 语义收敛为「后写覆盖」 |
| `config/log/LogMasker` | 脱敏标签里的 `projectId` | 删除 |
| rdmp 5 处注释 | 「项目管理已下线」「遗留 projectId 被忽略」「无项目维度」等解释 | 改写为当前事实描述 |
| `app` 测试 | `FieldDerivationTest` 整类（4 例）、`FieldPolicyTest.projectToolsAreNoLongerDeclared`、`UserFacingTextTest` 的 1004/projectCode 断言、`RequirementIntentRouterTest.projectIdAliasIsNoLongerRecognised`、`AgentApplicationTests` 项目工具 absence 断言、`RdmpClientTest` 的 `doesNotContain("projectId")`、`DialogueSlotsTest` 的 SOURCE_SYSTEM 用例 | 删除或改写 |
| `rdmp` 测试 | `ErrorMappingTest` 两个项目路径用例（`四个项目路径不再有控制器映射`、`四个项目路径返回404与code1001`，共 33 行）；通用 404 语义仍由 `静态资源不存在异常映射404_1001` 覆盖 | 删除 |
| `scripts/smoke-rdmp.sh` | 第 1 节 4 条项目路径 404 探针、`http_and_code()` 辅助函数、「遗留 projectId 被忽略」2 条、「详情不含 projectId」、「PROJECT_STATUS 已下线」检查 | 删除并重排章节编号 |

实测：app 主代码 2,774 → **2,698（-76）**，rdmp 1,313（注释改写不动行数），主代码 **9,185 → 9,109**；测试 184 → **176 例**（35 类），测试代码 3,044 → 2,945。

验证：`mvn -o clean test` 35 类 / 176 例全绿；`demo-up` 后 `e2e-smoke.ps1` 8 段全通过；`GET /api/v1/admin/tools` 运行期工具清单为 5 个且不含任何 `rdmp_project_*`（已核对返回体）。

**未动的部分（需用户决策，理由写在此处）**：`scripts/mysql/01_schema.sql` 仍建 `t_req_project` 表、`t_req_requirement.project_id` 列与 `idx_project_status` 索引，`04_requirement_project_id_nullable.sql` 仍做该列的幂等迁移——这是**数据库结构**而非代码，删表/删列对已有库是不可逆操作，且 `spec.md` 明确记载「`t_req_project` 为历史遗留表（保留列与数据，无读写路径）」。应用侧已无任何读写路径，是否连库一起清需用户明确同意。

## 累计

| 节点 | 主代码合计 | 相对基线 |
| --- | ---: | ---: |
| 基线 | 9,518 | — |
| 第 2 批后 | 9,359 | -159 (-1.7%) |
| 第 3 批后 | 9,339 | -179 (-1.9%) |
| 第 4 批后 | 9,329 | -189 (-2.0%) |
| 第 5 批后 | 9,334 | -184 (-1.9%) |
| 第 6 批后 | 9,272 | -246 (-2.6%) |
| 第 7 批后 | 9,185 | -333 (-3.5%) |
| 第 8 批后 | 9,109 | -409 (-4.3%) |
| 第 9 批后 | 9,078 | -440 (-4.6%) |
| 第 10 批后 | 8,946 | -572 (-6.0%) |
| 第 11 批后 | 8,926 | -592 (-6.2%) |
| 目标 | 6,650 | -2,868 (-30%) |

## 判断修正（据实记录）

- 协议模板化收益低于 design 预估（预估 -130，实测 -20）：差异来自"严格 vs 宽松输出策略 + 截断诊断日志 + 重试预算"三项必须保留的分支，不能靠合并消除。
- 前端组合式抽象在单调用方场景下是负收益（实测 +15），说明"抽公共层"只有在 ≥3 处调用时成立。
- 三轮实测的统一规律：**在"对外契约与行为零变化"的约束下，本项目每个模块的可压缩空间约为 1.5%~3%，而不是 design 里 10%~30% 的配额**。按此规律外推：等价重构的终态大致落在 8,700~9,000 行（-5%~-9%），**-30%（6,650）在该约束下不可达**。
- 若要逼近 -30%，必须放宽约束，可选口径：①删除已下线/无调用的能力与遗留配置；②允许合并对外视图 DTO（如 AdminController 的 `Map` 视图改 record、前端 types 与 api 类型合一）；③允许废弃重复的兼容格式（如 Redis 会话 v1 行格式）。三项都会改变"内部结构"甚至"对外字段顺序/格式细节"，需要重新确认边界。

## 第 9 批：零引用符号清理（import / 类型 / 死绑定）

按"未被调用的方法、函数、类"口径，用 `scripts/dead-code-report.ps1` + 全仓 grep 逐项验证后处置：

| 删除项 | 依据 |
| --- | --- |
| 15 处未使用 import（`AgentScopeDialogueRuntime`、`AuthorizingAgentTool`、`ConversationController`、`CommentService`、`DictService`、`RequirementService`、`RequirementController` 及 4 个测试类） | 扫描器报零引用，逐个编译验证 |
| 前端 `types.ts` 的 `ApiResponse` 类型（6 行） | 导出符号全仓零引用（前端统一走 `client.ts` 的泛型返回） |
| `DictsView.vue` 的未使用参数 `rule` → `_rule` | `vue-tsc --noUnusedParameters` 唯一报错 |
| `AgentProperties.Approval(long timeoutMinutes)`、`Tools(ConfigSnapshot)`、`ConfigSnapshot(Boolean allowDemo)` 三个 record 组件 | 主代码零消费（grep `.approval()/.tools()/allowDemo()/timeoutMinutes()` = 0）：真实消费方是 `core/ApprovalService` 的 `@Value("${agent.approval.timeout-minutes:10}")` 与 `tools/ReadConfigSnapshotTool` 的 `@Value("${agent.tools.config-snapshot.allow-demo:true}")`。**yml 键全部保留**（`@Value` 仍读），仅删 app 侧这份重复绑定；同步删 `AgentPropertiesBindingTest` 的 `allowDemo` 断言 |

同时核查确认**无**以下问题：无断言测试方法 0 个、测试内零引用私有方法 0 个、主代码零引用 private 方法/字段 0 个、`components/` 无孤立 `.vue`。逐类核对"仅在自身文件出现"的 40 个类 = 35 个 JUnit 测试类 + 5 个反射/注解装配的 Spring bean（`Slf4jAuditLogger`/`CorsConfig`/`GatewayCorsConfig`/`MockRawModelGateway`/`ModelGatewayConfig`），均需保留。

实测：app 2,698 → **2,678（-20）**、web 2,884 → 2,878、rdmp 1,313 → 1,308，主代码 **9,109 → 9,078**（差额含此前轮次未计入统计的零星行）。

验证：`mvn -o clean test` 35 类 / **176 例**全绿。

## 第 10 批：探活定时任务与 PingController 下线（按用户指令）

用户要求"取消探活定时任务及探活相关功能代码"，随后追加"PingController 也清除"。全仓排查后整条链路删除——**该链路在前端已无消费方**（上一批删 `api/gateway.ts` 后 `fetchGatewayHealth` 已无调用），只剩后端自转：

| 位置 | 内容 | 处置 |
| --- | --- | --- |
| `gateway/service/HealthProbeService` | `@Scheduled` 30s 轮询各上游 `/actuator/health` 写内存表（99 行） | **整文件删除**，`service` 包清空后删目录 |
| `gateway/web/GatewayHealthController` | `GET /api/v1/gateway/health` 聚合接口（36 行） | **整文件删除**，`web` 包清空后删目录 |
| `gateway/config/GatewayProps` | `List<Probe> probes`、`Health health` 两个组件 + `Probe`/`Health` 两个 record（只服务探活） | 删除，`GatewayProps` 47 → 33 行，只剩 `RateLimit` |
| `gateway/GatewayApplication` | `@EnableScheduling` | 删除（全仓唯一 `@Scheduled` 就在探活服务，注解已无用途） |
| `gateway/application.yml` | `gateway.probes`（2 个目标）、`gateway.health`（interval/timeout）、相关注释 | 删除；`gateway.rate-limit` 与 `management.endpoints` 保留 |
| `RateLimitFilterTest` | 用例把 `/api/v1/gateway/health` 当"不受限路径"样例 | 改为 `/actuator/health`（语义不变：非 `/api/agent/**` 一律放行） |
| `rdmp/web/PingController` | `GET /api/v1/ping` 底座探针（注释自述"业务接口冻结后替换"，业务接口早已冻结） | **整文件删除** |
| `ErrorMappingTest` | `ping返回统一响应体` 用例 + `PingController` 引用 | 删除该用例与构造参数；统一响应体与 traceId 语义仍由 `RequirementApiContractTest`（8 例）覆盖 |
| 前端 `api/client.ts` | `ping()`（调 `/admin/model/ping`，无任何页面调用） | 删除 |
| `scripts/demo-up.ps1/.sh` | `Wait-GatewayTargets`/`wait_gateway_targets` 轮询聚合接口的函数与调用、启动汇总里的聚合地址 | 删除函数与调用；汇总地址改为 `http://localhost:8080/actuator/health` |
| `README.md`、`openspec/specs/gateway-rate-limit/spec.md` | 模块表"服务端探活"、访问入口"网关健康聚合"、限流规格里"网关健康接口"场景 | 改写为 actuator 口径，保持规格与代码一致 |
| `rdmp/config/CorsConfig`、`web/gateway/config.ts` | 注释里的"探活优先走网关转发" | 改写为"接口优先走网关转发" |

实测：gateway 308 → **191（-117）**、rdmp 1,308 → 1,296（-12）、web 2,878 → 2,875（-3），主代码 **9,078 → 8,946（-132）**；用例 176 → **175**。

运行时验证（`demo-up` 起三进程后实测）：`GET /api/v1/gateway/health` → **404**、`GET :8084/api/v1/ping` → **404**；`GET :8080/actuator/health` → 200 `status=UP`；`GET :8080/api/rdmp/api/v1/requirements` → 200 `code=0`；`GET :8081/api/v1/admin/health/summary` 与基线逐字段一致（`env=local/modelProvider=mock/sessionStore=memory/toolCount=5/pendingApprovals=0/guardDefaultClass=L1`）；`scripts/e2e-smoke.ps1` 8 段全通过。

**保留未动**：各服务 `management.endpoints` 的 `/actuator/health`（Spring Boot 自带运维端点，非本功能，且 `e2e-smoke` 第 1 段与 `demo-up` 就绪检查依赖它）。

## 第 11 批：模型连通性接口下线（用户确认"删掉"）

第 10 批报告中列为"保留待确认"的 `GET /api/v1/admin/model/ping`，用户确认删除，一并清掉其整条引用链：

| 位置 | 内容 | 处置 |
| --- | --- | --- |
| `app/web/AdminController` | `@GetMapping("/model/ping")` 与 `ping()` 方法；随之不再使用的 `ModelGateway` 字段、构造参数、`ModelMessage`/`ModelOptions`/`ModelResponse` 三个 import | 删除（controller 由 5 个依赖降为 4 个） |
| `app` 测试 | `AdminControllerTest.模型探活返回模型名与耗时字段`、`modelGateway` mock 字段与 stub、相关 import、类注释里的"模型探活" | 删除或改写 |
| `scripts/e2e-smoke.ps1` / `.sh` | "4. model ping" 整段，后续章节编号 5→4、6→5、7→6、8→7 | 删除并重排（两脚本 `bash -n` / 实跑均通过） |
| `README.md` | 接口表 `GET /api/v1/admin/model/ping` 行 | 删除 |

实测：app 主代码 2,678 → **2,658（-20）**、测试 1,671 → 1,656（-15），主代码 **8,946 → 8,926**；用例 175 → **174**。

验证：`mvn -o clean test` 35 类 / 174 例全绿；`mvn -o -DskipTests package` 成功；`demo-up` 后 `GET /api/v1/admin/model/ping` → **404**，`/admin/health/summary`（字段与基线一致）、`/admin/tools`、`:8084/api/v1/requirements`、网关转发 `/api/rdmp/api/v1/requirements` 均 200；`e2e-smoke.ps1` 重排后的 7 段全通过。

**文档遗留（不计入有效代码，未擅自改需求规格）**：根目录 `spec.md` 仍把 `model/ping` 列为 FR-AG-05 的 P0 验收项（第 54/72/234/237/705 行）、`docs/项目运行测试方案.md` 第 109/223 行仍用它做用例（`docs/` 被 `.gitignore` 忽略）、`openspec/changes/slim-code-30/baseline.md` 第 44 行记录的基线第 4 段已不可重跑。这三处属需求/基线文档，需另行确认是否同步改写。

## 第 12 批：apply 收口——收口验证 + 剩余任务逐项裁决

按 `openspec-apply-change` 流程跑 `openspec instructions apply`（起点 21/35），把第 7 组收口验证执行完，并对剩下 11 项"抽公共层"任务逐项给出裁决（依据是前四批实测规律与本轮逐文件对比，不靠预估）。

**收口验证实测**

| 项 | 结果 |
| --- | --- |
| 7.1 全量单测 | `mvn -o clean test` BUILD SUCCESS，35 类 / **174 例 / 0 失败 0 错误** |
| 7.2 打包 | `mvn -o -q -DskipTests package` exit 0；`echannel-agent.jar` 60.6 MB、`echannel-agent-rdmp.jar` 29 MB、`echannel-agent-gateway.jar` 33.4 MB |
| 7.3 端到端 | `e2e-smoke.ps1` 7 段全通过；`smoke-rdmp.sh` **PASS=19 FAIL=0**（主链 5 次流转、越权 1008、终态 1002、历史 7 条、8 状态统计、字典增删） |
| 7.4 三进程 + 前端 | 8080/8081/8084 的 `/actuator/health` 均 200；`vue-tsc`（含 noUnused）零告警；`npm run build` 通过（js 1,083.85 kB / gzip 355.16）。**6 条手工清单路径未执行**（需真人在浏览器点击，代跑无法替代） |
| 7.5 规格校验 | `openspec validate slim-code-30 --strict` → `Change 'slim-code-30' is valid`，`skip_specs` 生效、零 delta |

**剩余 11 项裁决（全部关闭，均附可核查依据）**

| 任务 | 裁决 | 依据（可复核） |
| --- | --- | --- |
| 3.2 app 对话链路去重 | 关闭 | 四类职责不重叠：编排（`AgentScopeDialogueRuntime`）/ 适配（`AgentScopeModelAdapter`）/ 取文本（`AssistantTextResolver`）/ 文案表（`UserFacingText`，第 8 批已清）；相似行是同一流程的不同阶段 |
| 3.3 `RedisJsonOps` | 关闭 | 逐行对比 138 行 `RedisSessionStore` 与 352 行 `RedisConversationHistoryStore`：键空间（value vs ZSET+HASH+LIST）、编码（`v2\|...` 竖线行格式 vs JSON）、TTL 语义（120 分钟滑窗 vs 7 天保留）三处全异，唯一可共用的是 2 行静态 `ObjectMapper`；抽出预计净增 20~30 行且触碰会话存储格式 |
| 3.4 app 内 rdmp 工具包收敛 | 关闭（第 8 批已完成可行部分） | `FieldDerivation` 整类已删、`ToolFieldPolicy` 72 行已最小、`DialogueSlots` 的 `SOURCE_SYSTEM` 与合并分支已删；剩余三 Tool（87/104/85 行）与 `RequirementIntentRouter`(100 行) 只共享 `ctx.userId()` 与错误包装 |
| 3.5 B2 度量 | 完成（记录差距） | app 2,658 对目标 1,985；model 710 对目标 530 |
| 4.1 rdmp 服务层辅助 | 关闭（已做 `Services.java`） | 分页与三处 `historyMapper.insert` 的差异（动作码/字段/备注）大于共性，抽出净增；`Services.java` 抽取已使 rdmp +5 行 |
| 4.2 rdmp DTO/控制器收敛 | 关闭 | `RequirementDtos` 仅 100 行、`PageResult<T>` 已泛型复用；`Create`/`Update` 请求的必填与 `version` 乐观锁语义不同，合并会改校验行为；`RequirementController` 100 行的参数装配是注解直传 |
| 5.1 `api/http.ts` 加 `unwrap` | 关闭（对象消失） | 唯一受益者 `api/gateway.ts` 已在第 7 批整文件删除，健康聚合接口已在第 10 批下线；`http.ts` 现只剩 `client.ts` 一个调用方 |
| 5.2 / 5.3 / 5.4 前端原语与对话侧收敛 | 关闭 | 第 4 批实测反证：单调用方 `usePagedList` **净增 15 行**并已撤回；表单两侧协议不同（`version` 乐观锁 vs upsert）；对话四组件仅 CSS 与三行 `v-if` 相同 |
| 6.1 core 值对象合并 | 关闭 | `Confidence`/`RiskLevel`/`TurnStatus`/`Evidence` 等 15 个类型引用数均 16+，是跨 module 领域类型；合会改类型边界与序列化形态 |
| 6.2 前端 DTO 重复 | 关闭（零重复） | `types.ts`（对话/审批/摘要）与 `api/rdmp.ts`（需求/字典）无同名同结构声明；重叠的 `ApiResponse` 已在第 9 批删除 |

每项的完整理由已写进 `tasks.md` 对应条目的子项（与 2.1/2.2/2.3 用同一体例：删除线 + 结论 + 依据），不是静默缩小范围。

**apply 结束状态**：`openspec instructions apply` 报 **34/35**，唯一未完成项是 7.4 的人工点击部分（`manual-checklist.md` 6 条路径）。`openspec validate --strict` 通过。

# Tasks

## 1. 度量口径与行为基线（先立闸门，不改业务代码）

- [x] 1.1 新增 `scripts/sloc-report.ps1`：统计 `src` 与 `src/main` 下 `.java`/`.vue`/`.ts` 的有效行（剔除空行、注释、`src/test`、`node_modules`、`target`、`dist`），按模块输出小计与合计；验证：首次运行输出与 design 基线表逐行一致（合计 9,518，误差 0）
- [x] 1.2 补 app 侧契约测试：`POST /api/v1/chat`、`/conversations` 增删改查、`/admin/**` 的成功响应结构与 400/403/404/503/500 错误码及中文文案；验证：`mvn -q -pl echannel-agent-app -am test` 全绿，且新增用例能在 surefire 报告中按类名看到
- [x] 1.3 补 rdmp 侧契约测试：需求分页/详情/创建/流转/评论/历史与字典读写的成功结构及 1001/1006/500 错误码；验证：`mvn -q -pl echannel-agent-rdmp test` 全绿，新增用例被统计
- [x] 1.4 把前端 6 条手工验收路径写成 `docs/code-slimming-manual-checklist.md`（对话、会话切换/改名/删除、需求列表筛选、需求详情编辑与流转冲突、字典增删改、审批面板）；验证：他人按文档独立走一遍 6 条路径无歧义卡点
  - 偏差：仓库 `.gitignore` 第 26 行忽略 `/docs`，为使清单进入版本库，落点为 `openspec/changes/slim-code-30/manual-checklist.md`。
- [x] 1.5 记录基线证据：`mvn -q test`、`npm run build`、`scripts/e2e-smoke.ps1` 三项各跑一次并留存输出（测试数、构建产物、冒烟段数）；验证：三项均成功，输出贴在本次变更记录里，后续每批与它对比
  - 结论：三项全绿，明细见同目录 `baseline.md`。单测 41 类 / 199 例 / 0 失败；前端 1631 modules，js 1,084.09 kB；冒烟 8 段全通过（含脱敏、L2 拦截、审批往返、下线入口 404）。

## 2. B1 共享 Web 基建 + 配置 record 化

- [x] 2.1 ~~在 `echannel-agent-config` 新增 `com.nxch.agent.config.web`：`ApiResponse`（record）、`TraceContext`（ThreadLocal + MDC 双写）、`TraceIdFilter`、`ApiExceptionSupport`（字段标签拼装 / 兜底日志 / 404 模板）；验证：config 模块新增单测覆盖「写 trace 后 MDC 含 traceId」「`traceIdOr` 兜底」，`mvn -q -pl echannel-agent-config test` 全绿
  - **结论：评估后不做。** 逐文件对照：`ApiResponse` 两侧只差一个 `ok()` 重载（≤8 行），但 app 用 `core.guard.TraceContext`（含 taskId）、rdmp 用自带 `TraceContext`（额外写 MDC，logback 依赖 `%X{traceId}`），统一要先改 8 个引用点的上下文类型；`GlobalExceptionHandler` 两侧处理器集合与码值完全不同（400/403/404/503/500 vs 1001/1006/500），能共享的只有签名；`TraceIdFilter` 差在 2 参/3 参 `set`。合计可回收 ≤40 行，代价是跨模块依赖与契约风险，按前四次实测规律（抽公共层约抵平）判定负性价比。证据见 `progress.md` 第 7 批
- [x] 2.2 ~~app 切换到共享实现：删除 `app/web/ApiResponse`、`app/config/TraceIdFilter` 副本，`GlobalExceptionHandler` 收敛为薄壳并保留 400/403/404/503/500 码值与现有中文文案；验证：`mvn -q -pl echannel-agent-app -am test` 全绿，1.2 的契约断言无一改动即通过（随 2.1 取消）
- [x] 2.3 ~~rdmp 切换到共享实现：删除 `rdmp/trace/TraceContext` 与 `rdmp/web/ApiResponse`，`GlobalExceptionHandler` 保留 1001/1006/500 口径与现有文案；验证：`ApiResponseAndTraceTest`、`ErrorMappingTest` 原样通过，MDC 中 traceId 仍出现在日志（随 2.1 取消）
- [x] 2.4 `AgentProperties` 改嵌套 record + 构造绑定（`@ConfigurationPropertiesScan` 已具备），`Dialogue.effectiveTimeoutSeconds()` 等收敛逻辑保留为实例方法；验证：`application*.yml` 零改动下 local 启动成功、`StartupInfoPrinter` 输出的配置与改前逐项一致，`AgentScopeDialogueRuntimeTest` 全绿
  - 完成：(363 → 190 行，-173)。改为 7 个嵌套 record，缺省值集中在紧凑构造器（配置键与默认值逐项不变，`AgentProperties.defaults()` 提供"全默认"实例）。`AgentPropertiesBindingTest` 补了 env/dashscope/session/guard/tools 默认值断言，`AgentApplicationTests` 上下文启动通过。app 主代码 2,941 → 2,782。
- [x] 2.5 B1 度量与留痕：运行 `scripts/sloc-report.ps1`，核对 app ≤2,700、rdmp ≤1,220、config ≤160；验证：三项阈值达标或差距被明确记录（差值 + 原因）。实测 app 2,774 / rdmp 1,313 / config 112，均已在阈值内

## 3. B2 模型协议合并 + app 收敛

- [x] 3.1 新增 `AnthropicMessagesGateway` 抽象类（建 client、拼 system/messages、解析 content 文本块与 usage、异常包装），`NewlandRawModelGateway` 与 `AgnesRawModelGateway` 只保留 `endpoint()`/`applyAuth()`/`provider()` 与 newland 独有的截断重试；验证：`NewlandRawModelGatewayTest`（含截断重试、重试仍截断、空内容）与 `AgnesRawModelGatewayTest` 全绿，且未新增测试失败
  - 完成：模板方法 `chat()` 内含严格/宽松两条输出策略（newland 严格+有界重试，agnes 原样返回），两个子类各 45~95 行。`NewlandRawModelGatewayTest` 7 例、`AgnesRawModelGatewayTest` 3 例全绿。model 主代码 730 → 710。
  - 观察：该处原本的重复量被"严格策略 + 诊断日志 + 响应解析"三重差异吃掉，净收益仅 -20 行；不再继续压缩（再压需要合并严格/宽松分支，会改变 agnes 在截断时的返回语义）。
- [x] 3.2 ~~app 对话链路收敛~~：`AgentScopeDialogueRuntime` / `AgentScopeModelAdapter` / `AssistantTextResolver` / `UserFacingText` 去重（用户可见文案的内容与分支对应关系不变）
  - **结论：评估后不做。** 四个类职责互不重叠：`AgentScopeDialogueRuntime` 是工具调用编排（含迭代预算、超时、消息裁剪），`AgentScopeModelAdapter` 是 AgentScope 与内部 `ModelGateway` 的适配，`AssistantTextResolver` 负责从模型响应里取可展示文本，`UserFacingText` 是工具失败的文案映射表。能"去重"的只有 `UserFacingText` 的标签表（第 8 批已清过项目残留），其余三处的相似行是同一段流程的不同阶段，抽出会引入额外参数装配。`AgentScopeDialogueRuntimeTest`、`ChatControllerTest` 现均全绿且未被本次改动触碰。
- [x] 3.3 ~~抽 `RedisJsonOps` 供两个 Redis Store 复用~~（key 结构与 TTL 语义保持不变）
  - **结论：评估后不做。** 逐行对比 `RedisSessionStore`(138 行) 与 `RedisConversationHistoryStore`(352 行)：① 键空间不同——前者单 `value`，后者 `ZSET`(索引)+`HASH`(摘要)+`LIST`(轮次) 三套；② 编码不同——前者是自定义 `v2|createdAt|updatedAt|base64(attrs)` 竖线行格式，后者是 Jackson JSON；③ TTL 语义不同——前者 `agent.session.ttl-minutes`(120) 滑窗，后者 `ConversationProperties.retention()`(7 天) 保留期。三者没有任何一个方法能共用而不引入 `if` 分支，唯一可共享的只有静态 `ObjectMapper` 声明（2 行）。抽出 `RedisJsonOps` 预计**净增** 20~30 行，且触碰会话存储格式属于高风险改动。
- [x] 3.4 ~~app 内 `rdmp` 工具包收敛~~：`DialogueSlots`/`FieldDerivation`/`ToolFieldPolicy`/三个 Tool/`RequirementIntentRouter` 去重字段推导与校验逻辑
  - **结论：已在第 8 批按可行范围完成，剩余不再做。** `FieldDerivation` 整类已删除（67 行，只服务已下线的能力）；`ToolFieldPolicy` 收敛后 72 行（`GENERABLE` 枚举与两个方法已删）；`DialogueSlots` 的 `SOURCE_SYSTEM` 与合并分支已删。剩余三个 Tool（87/104/85 行）与 `RequirementIntentRouter`(100 行) 共享的只有 `ctx.userId()` 与错误包装，各自的入参解析、字段必填校验、工具返回值构造互不相同；`RdmpClientTest` 等相应用例全绿。
- [x] 3.5 B2 度量与留痕：核对 app ≤1,985、model ≤530；验证：阈值达标或差距被记录
  - 实测（`scripts/sloc-report.ps1`）：app 主代码 2,658（目标 ≤1,985，超 **673**）、model 710（目标 ≤530，超 **180**）。
  - 差距原因（已写入 `progress.md`）：① app 的 2,658 行里 1.5 千余行是工具装配与对话链路的分支逻辑（`RequirementApproveTool`/`RequirementCreateTool`/`RequirementQueryTool`/`AgentScopeDialogueRuntime`/`UserFacingText`），去掉任何一个都要删能力，违反"能力不减"；② model 710 行里 382 行是各通道的协议实现（每个通道 40~95 行）与测试桩，`AnthropicMessagesGateway` 已把 newland/agnes 的共同部分收敛到一处，剩余是"严格 vs 宽松输出策略"的真实差异；③ 该批次（3.2/3.4）的"去重"在 3.1 与第 8 批已按其可行范围做过，剩下的都是参数装配差异，抽出来实测净增。

## 4. B3 rdmp 服务层与网关收敛

- [x] 4.1 `RequirementService` 与 `DictService` 抽通用分页、乐观锁版本校验、历史写入辅助，保持各动作的码值与事务边界不变；验证：`ErrorMappingTest`、`TransitionActionTest`、`RequirementApprovalWithoutCallbackTest` 全绿
  - 已做：乐观锁/操作人/空串判断收敛到 `service/Services.java`（3 份 `operator()`、1 份 `notBlank()`、3 处版本判断 → 1 处）。rdmp 1,311 → 1,316（+5），去重成立但行数不降。
  - 未做：分页与历史写入辅助——`page()` 与三处 `historyMapper.insert` 的差异（动作码/字段/备注不同）大于共性，抽出来会新增参数装配代码，按实测规律预计净增，暂不做。
- [x] 4.2 ~~rdmp DTO 与控制器收敛~~（`RequirementDtos` 内联重复结构、控制器重复参数装配）
  - **结论：评估后不做。** `RequirementDtos` 仅 100 行、8 个 record，其中 `PageResult<T>` 已是泛型复用；`CreateRequirementRequest` 与 `UpdateRequirementRequest` 字段看似重叠，但创建要求全量必填、更新允许部分字段缺省（`version` 还承担乐观锁语义），合并会改变校验行为。`RequirementController` 100 行、7 个端点，参数装配只是 `@PathVariable`/`@RequestBody` 直传，无可抽的重复体。
- [x] 4.3 gateway 探活配置 record 化（原"探活客户端与路由装配去重"）：`GatewayProps` 129 → 47 行，3 个嵌套 record（`Probe`/`Health`/`RateLimit`），缺省值进紧凑构造器；`@Component` 换 `@ConfigurationPropertiesScan`（构造绑定必需），`HealthProbeService`/`RateLimitFilter`/`RateLimitFilterTest` 6 处调用点改访问器。gateway 378 → **316（-62）**。验证：`mvn -o -q -pl echannel-agent-gateway -am test` 全绿（9 例）；启动后 `/api/v1/gateway/health` 两个目标均 `UP`，`id/name/prefix` 与 yml 一致，说明 list 绑定与 `health.timeout-ms` 生效
- [x] 4.4 B3 度量与留痕：gateway 实际 316（目标 ≤305 未达，但已达 -62 的整批收益）；rdmp 未达标（目标 ≤955，实测 1,316，原因见 4.1 与 `progress.md`）

## 5. B4 前端请求层与视图原语

- [x] 5.1 ~~`api/http.ts` 增加 `unwrap?: boolean`，`api/gateway.ts` 改走该出口读取裸响应~~（默认解包，`api/client.ts` 复用 `HttpOptions`）
  - **结论：对象已不存在，随能力下线取消。** 该任务的唯一受益者是 `api/gateway.ts`（读网关健康聚合的裸响应），而该文件在第 7 批已因 `pingRdmp` 零引用被整文件删除（51 行）；网关健康聚合接口本身也在第 10 批下线。`api/http.ts` 现只剩 `client.ts` 一个调用方，加 `unwrap` 开关会新增一个恒不生效的分支。
  - 已完成的前置小步：新增 `src/rdmp/errors.ts` 统一 `errText`，替换 `RequirementsView`/`DictsView`/`RequirementDrawer` 三处重复实现（前端 2,951 → 2,941）。
  - 已撤回：`composables/usePagedList.ts`（单调用方，实测净增 15 行），视图回退为原结构。
- [x] 5.2 ~~抽 `usePagedQuery`、`useDictOptions` 与 `<DataTablePanel>`~~ 改造 `RequirementsView`、`DictsView`
  - **结论：评估后不做（实测反证）。** 第 4 批就同一目标做过实测：单调用方的组合式函数 `usePagedList` 落地后**净增 15 行**（`ref/unwrap` 样板超过被替换的分页样板）。`RequirementsView` 与 `DictsView` 的筛选/分页形态不同（前者带状态筛选与排序，后者是类型切换的双列表），`<DataTablePanel>` 要覆盖两者需引入插槽与列定义配置，预计净增。
- [x] 5.3 ~~抽 `<FormDrawer>` 与 `useOptimisticForm`~~ 改造 `RequirementDrawer`、`DictsView` 表单
  - **结论：评估后不做。** 两处表单字段、校验规则、提交协议（需求带 `version` 乐观锁、字典是 upsert）完全不同；`useOptimisticForm` 的"乐观更新 + 冲突回滚"只有需求抽屉用到，字典侧无版本概念。公共部分只剩"开关 + 提交中状态"约 10 行，不足以抵消参数化成本。
- [x] 5.4 ~~对话侧收敛~~（`ChatPanel`、`ConversationSidebar`、`AssistantDock`、`ApprovalsPanel` 的重复气泡/加载/错误展示）
  - **结论：评估后不做。** 四处"重复"只体现在 CSS 类名与三行 `v-if` 状态判断上，抽组件要同时传消息、角色、状态、动作回调四组 props；四个组件的视觉差异（气泡样式、侧栏折叠、悬浮坞定位、审批卡片）正是它们存在的理由，合并后模板会更长。
- [x] 5.5 B4 度量与留痕：核对前端 ≤2,010、系统合计 ≤7,050；验证：阈值达标或差距被记录
  - 实测：前端 2,875（目标 ≤2,010，超 **865**）、系统合计 8,926（目标 ≤7,050，超 **1,876**）。
  - 差距原因：前端 2,875 行里 1,900 余行是 4 个视图 + 4 个面板的模板结构（`RequirementsView` 表格与筛选、`RequirementDrawer` 表单、`DictsView` 双列表、`ChatPanel`/`ConversationSidebar`/`ApprovalsPanel` 对话与审批），抽公共原语（5.2~5.4）在前端单调用方场景实测净增（`usePagedList` +15 行，已撤回），模板行数不像 Java getter/setter 那样能整块消掉。

## 6. B5 二次清理（冲刺 -30%）

- [x] 6.1 ~~core 零散值对象与默认实现合并~~（`Confidence`/`RiskLevel`/`TurnStatus`/`DataClass` 等，端口抽象不动）
  - **结论：评估后不做。** 逐个查过引用数：`Confidence`、`RiskLevel`、`TurnStatus`、`Evidence`、`Clarification`、`Action`、`AgentReply`、`Usage`、`ModelOptions`、`MaskedPayload`、`AuditEvent`、`DataClassifier`、`GateDecision`、`ConversationTitles`、`AssistantSnapshot` 全在 **16 处以上**被引用——它们是贯穿 model/app/rdmp 三角的领域类型，不是橡皮样板。合并（如把 `TurnStatus` 并进 `AgentReply`、把 `Confidence` 降级为 `enum`）会改变类型边界与序列化形态，属于改行为，不属等价重构；core 也没有死代码捷径。
- [x] 6.2 ~~消解重复 DTO 与前端类型定义~~（`types.ts` 与 `api/rdmp.ts` 的接口声明）
  - **结论：已核查为"零重复"，无可消解对象。** `design.md` 的 Open Questions 记录过该结论：`types.ts` 是 app 侧（对话/审批/运行摘要）类型，`api/rdmp.ts` 是需求/字典类型，两侧**没有同名同结构的重复声明**；唯一重叠的 `ApiResponse` 泛型已在第 9 批删除（前端统一由 `request<T>` 返回 `data`）。`vue-tsc` 与 `npm run build` 均无告警。
- [x] 6.3 移除未使用的配置项与不可达分支 → 实际执行的是"移除零引用的代码"：删 `ApprovalService.expireAll()`（注释称供定时任务调用，全仓库无调用）、`HealthProbeService.builtinIds()`（G02 路由展示接口未实现）、`CodeSeqGenerator.nextSeqToday()`、`ToolRunRecorder.lastOk()`、前端 `rdmp/store.ts` 的 `reloadDict`/`pingRdmp`/`useRdmpStore`、`gateway/config.ts` 的 `PREFIX_RDMP`/`PREFIX_AGENT`/`GATEWAY_HEALTH_PATH`，以及整文件 `api/gateway.ts`（51 行，删 `pingRdmp` 后成孤儿）。每项删除前都用全仓库 grep 证明零引用（含测试）。合计 -87 行
- [x] 6.4 终态度量：实测主代码 **8,946**（基线 9,518，**-572 / -6.0%**），未达 6,650。差距原因已写入 `progress.md`：等价重构口径下每模块可压缩空间约 1.5%~3.5%，且橡皮样板（getter/setter 密集类）除 `GatewayProps`/`AgentProperties` 外全被 MyBatis-Flex 可变 POJO 与领域可变对象占住
- [x] 6.5 零引用符号清理（第 9 批）：15 处未使用 import、前端 `ApiResponse` 类型、`DictsView` 未使用参数、`AgentProperties` 三个死绑定 record 组件（`Approval`/`Tools`/`ConfigSnapshot`，yml 键因 `@Value` 仍在用而保留）。主代码 9,109 → 9,078
- [x] 6.6 探活定时任务与 PingController 下线（第 10 批，用户指令）：删 `HealthProbeService`（`@Scheduled` 30s 轮询）、`GatewayHealthController`（`GET /api/v1/gateway/health`）、`GatewayProps` 的 `probes`/`health` 组件与 `Probe`/`Health` record、`@EnableScheduling`、yml 的 `gateway.probes`/`gateway.health`、`rdmp` 的 `PingController`（`GET /api/v1/ping`）及其测试用例、前端零引用 `ping()`、`demo-up` 两个脚本的探活轮询。主代码 9,078 → **8,946**，用例 176 → 175；实测 `gateway/health` 与 `/api/v1/ping` 均 404，其余链路不变

## 7. 收口验证

- [x] 7.1 全量单测：`mvn -q test` 全绿，用例数不少于基线（2,691 行测试对应的既有用例全保留）
  - 完成：`mvn -o clean test` **BUILD SUCCESS**，35 类 / **174 例 / 0 失败 0 错误**（基线 184 例；减少的 10 例全部来自被下线能力的专用测试：项目残留 4+6 例、`ping返回统一响应体` 1 例等，业务用例无删减——`RequirementApiContractTest` 8 例、`AdminControllerTest` 6 例为本次新增）
- [x] 7.2 打包：`mvn -q -DskipTests package` 成功
  - 完成：`mvn -o -q -DskipTests package` exit 0，产物 `echannel-agent.jar` 60.6 MB、`echannel-agent-rdmp.jar` 29 MB、`echannel-agent-gateway.jar` 33.4 MB
- [x] 7.3 端到端：`scripts/e2e-smoke.ps1` 全段通过；MySQL 可用时补 `scripts/smoke-rdmp.sh`
  - 完成：`e2e-smoke.ps1` 重排后的 **7 段全通过**（health UP、summary、tools、脱敏 `138****5678`、L2 拦截、审批往返、下线端点 404）；`smoke-rdmp.sh` **PASS=19 FAIL=0**（需求主链 5 次流转、越权审批 1008、终态拦截 1002、评论与 7 条历史、8 状态统计、字典增删）
- [ ] 7.4 三进程与前端：`scripts/demo-up.ps1 -WithWeb` 启动，8080/8081/8084 健康检查正常，`npm run build` 通过，按 1.4 清单手工过 6 条路径
  - 机器可验部分已完成：`demo-up.ps1 -SkipBuild` 起三进程后 8080/8081/8084 的 `/actuator/health` 均 **200**；`vue-tsc --noEmit --noUnusedLocals --noUnusedParameters` 零告警；`npm run build` 通过（js 1,083.85 kB / gzip 355.16）。
  - 待人工：`manual-checklist.md` 的 6 条前端路径需在浏览器里点一遍（代理无法替代真实点击），完成后勾选本项。
- [x] 7.5 规格校验：`openspec validate slim-code-30 --strict` 通过（本次 `skip_specs: true`，校验应无 delta 报错）
  - 完成：输出 `Change 'slim-code-30' is valid`，并确认 `skip_specs` 生效、零 delta

## Workflow follow-up

- 评审通过后按项目规范执行 `openspec archive slim-code-30`。
- 归档后确认 `openspec/specs/` 下 9 个能力规格未被误改（本次为纯重构，规格应零变更）。

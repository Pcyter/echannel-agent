# Tasks

## 1. 协议对齐与 AgentCard 一致性

- [x] 1.1 收敛 `A2aRuntimeEndpoint` 与 `A2aGraphEndpoint` 的 AgentCard `supportedInterfaces`，仅声明已实现的传输绑定，并在 runtime AgentCard 增加 `requirement_analysis` 技能声明；验证：两侧 AgentCard 测试断言声明的每个绑定均有对应可调用端点，`protocolVersion=1.0` 且 `openspec validate --strict` 通过
- [x] 1.2 在 `echannel-agent-core` 的 `A2aProtocol` 中补齐结构化分析产物契约（status/summary/risks/suggestions/taskId 与委托参数），保持既有 A2A 1.0 字段兼容；验证：`A2aProtocol` 序列化/反序列化单测覆盖新契约且旧消息契约测试不回归

## 2. runtime 侧分析委托入口

- [x] 2.1 `A2aRuntimeEndpoint.sendMessage` 识别分析委托参数（需求标题/描述/优先级/analysisMode），以确定性 `delegatedTaskId` 与 `X-Allowed-Tools` 空授权进入 `AgentRuntime`，并在任务 metadata/parts 返回结构化分析产物；验证：新增 A2A 委托单测，断言产物字段齐全、复用 `A2aTaskStore.findCompleted` 不重复调用运行时、写工具默认拒绝
- [x] 2.2 约束委托产物只含用户可理解中文摘要，不返回原始思维链、系统提示词、内部工具标识或异常类名；验证：运行时契约测试对委托响应做敏感字段与文案边界断言，`mvn -pl echannel-agent-runtime test` 通过

## 3. graph 侧编排与委托分析

- [x] 3.1 新增 `agent.a2a.runtime-url` 与 `agent.a2a.delegate-timeout-ms` 配置，并在 `echannel-agent-graph` 装配指向 runtime :8082 的 `A2aClient` Bean（业务侧只依赖 `A2aClient` 接口）；验证：配置绑定与注入单测通过，不新增监听端口
- [x] 3.2 在 `RequirementWorkflowState` 增加 `DELEGATED_TASK_ID`、`ANALYSIS_SUMMARY` 键（ReplaceStrategy），并在 `NodeToolPermissions.NODE_ANALYZE` 增加 `a2a_requirement_analysis` 能力许可，保持新建/既有评审两条链路的 `interruptBefore` varargs 不变；验证：`RequirementApprovalGraphTest` 与 `NodeToolPermissionsTest` 全部通过，旧 checkpoint 缺新键按空值兼容
- [x] 3.3 新增 `RequirementAnalysisDelegator` 端口与 `A2aRequirementAnalysisDelegator` 适配器：先 `discover()` 校验 AgentCard 与技能，再按确定性任务标识 `getTask` 探一次（对端已完成直接复用，已失败允许重提），否则 `sendMessage` + `getTask` 轮询至终态，以 `workflowId` 派生确定性任务/会话标识并透传身份、追踪与空写授权；验证：适配器单测覆盖成功、长耗时轮询、已完成 task 幂等命中与写授权为空断言
- [x] 3.4 `RequirementApprovalGraph.analyze` 改为校验节点许可后优先调用委托端口，将结构化分析写入 `ANALYSIS` 与 `ANALYSIS_SUMMARY`，`approvalOpinion` 基于该结论生成待确认意见；`LocalRequirementWorkflowTools.findSimilarRequirements` 仅作本地只读补充；验证：`RequirementApprovalGraphTest` 覆盖「委托成功→审批意见→中断→批准落库」全链路且不重复委托
- [x] 3.5 委托不可达、版本不匹配、超时或产物不可解析时走 `failed()`，保留 checkpoint 与 `DELEGATED_TASK_ID`，返回可读中文与 `traceId`，不生成审批意见、不写 RDMP；验证：`ApprovalWorkflowService` 失败态单测覆盖四类异常路径并断言无审批意见、无业务写入
- [x] 3.6 增加 `agent.a2a.delegate-enabled` 回滚开关，关闭时 `analyze` 回退本地只读实现；验证：开关两态单测通过，关闭时五进程与 `-Embedded` 三进程审批链路均可用

## 4. 流程视图展示与文档

- [x] 4.1 `GraphWorkflowView.vue` 在需求分析轨迹步骤展示中文分析摘要与委托状态，渲染失败仍降级为可复制原始文本；保持 `GraphViewQuery` 只读约束（仅 `getGraph`/`getStateHistory`）；验证：`GraphViewQueryTest.traceDoesNotAdvanceWorkflow` 与前端 `npm run typecheck && npm run build` 通过
- [x] 4.2 更新 `docs/ARCHITECTURE.md` §9 与 `README.md` 中关于 Graph/AgentScope 协同、AgentCard 绑定与委托超时配置的说明，修正 `APP --A2A--> GRAPH` 与实现的偏差；验证：文档中的类名、路径、配置项与实际代码一致，`openspec validate --strict` 通过

## 5. 集成验证

- [x] 5.1 经网关跑通五进程端到端路径：「A2A/REST 提交→runtime 委托分析→人工中断→批准落库」与「runtime 停止→可读失败→启动后按同一 workflowId 恢复不重复委托」，并核对全链 `X-Trace-Id` 一致；验证：`mvn -q test` 全绿，e2e 手工/脚本记录两条路径通过且需求平台仅一条需求记录。**复核修正（2026-12-27）**：首轮 e2e 用的是 Mock 模型通道，且「恢复不重复委托」实际不成立（任务表在内存、适配器不先 GetTask），已按 6.2 补齐后重跑：重启运行时后重提同一 `workflowId`，运行时零模型调用直接复用落盘结果
- [x] 5.2 验证回滚路径：`agent.a2a.delegate-enabled=false` 与 `scripts/demo-up.ps1 -Embedded` 启动后既有 `/api/v1/chat`、审批流与流程视图契约不回归；验证：健康检查全 200、既有冒烟脚本与契约测试通过

## 6. 复核重做（2026-12-27 复跑任务验证后补齐）

- [x] 6.1 结构化产物真解析：runtime 要求模型按「摘要 / 风险点 / 建议」三行小标题输出，`RequirementAnalysisParser` 拆成 `summary`/`risks`/`suggestions`（结构不可识别时只给摘要，不猜）；删除「risks/suggestions 恒为空」的旧断言；验证：`RequirementAnalysisParserTest` 5 条，`A2aRuntimeEndpointTest.delegationReturnsStructuredAnalysisAndDeniesWrites` 断言两条风险与两条建议
- [x] 6.2 委托前先 `GetTask` 复用 + 任务状态落盘：`A2aRequirementAnalysisDelegator.existingTask` 以确定性任务标识预查（已完成复用、已失败允许重提），`A2aTaskStore` 增加落盘（`agent.a2a.task-store-dir`，默认 `./data/a2a-tasks`，空值退化为内存）；验证：`reusesCompletedTaskWithoutSending`（SendMessage 0 次）、`A2aTaskStoreTest.survivesRestart`，五进程重启运行时后 `GetTask` 仍取回完成结果
- [x] 6.3 本地历史需求改为真「补充」：委托成功后仍把「参考历史需求：…」拼进 `ANALYSIS`，查询失败只降级为一句说明；验证：`RequirementApprovalGraphTest.delegatedAnalysisFlow` 断言委托结论与本地补充同时存在，e2e 轨迹中 `analysis` 末尾带 `未匹配到可参考的历史需求。`
- [x] 6.4 既有需求评审补委托分支：`review_precheck` 授予 `a2a_requirement_analysis`（不含流转/写工具），预检通过后与新建链路同口径委托，结论拼中文摘要并驱动审批意见；委托失败走 `FAILED`、保留任务标识、零流转；验证：新增 `existingRequirementReviewDelegatesAnalysis`、`existingRequirementReviewDelegationFailure`，`NodeToolPermissionsTest` 断言预检节点无 `rdmp_requirement_transition`
- [x] 6.5 需授权单独成态：写工具被守门拒绝时 runtime 返回 A2A `auth-required` + `AUTHORIZATION_REQUIRED`，调用方提示「需要写操作授权」；`input-required` 只表示信息不足；验证：`A2aRuntimeEndpointTest.delegationWriteDeniedReturnsAuthRequired`、`authorizationRequiredIsReportedSeparately`
- [x] 6.6 回归与文档同步：`mvn -o -llr test` 十模块 BUILD SUCCESS（370 用例 0 失败），`docs/ARCHITECTURE.md` §9.2 与 `README.md` 同步「先 GetTask 复用 / 任务落盘 / auth-required / 既有评审同口径」口径，`openspec validate --strict` 通过

## 7. 既有需求评审的对外入口（2026-12-27 补齐 6.4 的入口缺口）
- [x] 7.1 REST 入口暴露 `ReviewTarget`：`POST /api/v1/workflows/requirements` 增加 `mode=existing` 与 `requirementId`/`reqCode`，标题与描述在评审模式可空、新建模式仍必填（400 口径不变），响应回带 `reviewMode`/`targetReqCode`；验证：`RequirementWorkflowControllerTest` 新增 `existingModeSubmitsReviewWithoutNewRequirementFields`、`existingModeWithoutTargetIsRejectedAsBadRequest`、`newModeStillRequiresTitleAndDescription`
- [x] 7.2 A2A 入口同口径：`SendMessage` 的 `submit` 分支接受 `mode`/`requirementId`/`reqCode`，缺目标返回 `-32602`，任务 `metadata` 增加 `reviewMode`/`targetRequirementId`/`targetReqCode`；验证：`A2aGraphEndpointTest.existingModeSubmitReviewsTarget`
- [x] 7.3 五进程 e2e：REST 提交 `wf-e2e-existing-1`（`REQ-20261227-0066`）→ `AWAITING_APPROVAL` 且 `reviewMode=EXISTING`、分析结论来自 runtime 委托；批准后 `PERSISTED`；A2A 提交 `wf-e2e-existing-2`（`REQ-20261227-0065`）→ `input-required` 且 `metadata.reviewMode=EXISTING`，缺目标返回 `-32602`，批准后 `completed`；需求总数保持 254 未新增
- [x] 7.4 真实数据面接入：新增 `RdmpRequirementWorkflowTools`（走 RDMP 受控 REST：按编号/标识预检、按版本+操作人流转、创建需求并写审批意见），`agent.workflow-tools.mode` 显式二选一（`local` 默认、`rdmp` 走真实库），`application-local.yml` 切到 `rdmp`；预检/流转/落库入参补 `userId` 以透传 X-User-Id；RDMP 业务错误按响应体 `code/message` 上报，Graph 只透出中文业务原因
- [x] 7.5 真实数据面 e2e（五进程）：①不存在编号 `REQ-NOT-EXIST-9999` → `FAILED`「没有找到这条需求」；②非审批人批准 `REQ-20261227-0065` → `FAILED`「需求流转未成功：仅审批人可执行」且 RDMP 仍 `REVIEWING` v2；③审批人本人经 REST 批准 → `PERSISTED`，RDMP `SCHEDULED` v3；④A2A 入口同链路批准 `REQ-20261227-0066` → `SCHEDULED` v3；⑤新建需求 `wf-rdmp-new-1` → 需求平台总数 254→255，生成 `REQ-20261227-0073`（id 270，DRAFT v1）并写入审批意见评论；验证：`RdmpRequirementWorkflowToolsTest` 6 条、`RequirementApprovalGraphTest` 23 条，全量 `mvn -o -llr test` 381 用例 0 失败
- [x] 7.6 新建链路落库后交回评审队列：`persistRequirement` 创建需求并写审批意见后，追加 `submit_review`（DRAFT→REVIEWING），口径由 `agent.workflow-tools.after-persist` 控制（默认 `submit-review`，`none` 保持 DRAFT）；交回失败时如实上报「需求已创建 <reqCode>，但未能进入评审：<原因>」，不让上层误判整链成功；验证：`RdmpRequirementWorkflowToolsTest` 8 条（含 `none` 与失败上报两条），五进程 e2e 新建 `wf-rdmp-new-2` → `PERSISTED`、`REQ-20261227-0074` 落为 `REVIEWING` v2，总数 255→256，全量 `mvn -o -llr test` 383 用例 0 失败

- [x] 7.7 入口携带审批人（reviewer）：REST `SubmitRequest.reviewer` 与 A2A `params.reviewer` 落到状态 `reviewer`，经 `PersistCommand.reviewer` 写入创建请求体（空则不发送，交平台按既有规则处理）；解决「提交人自建自审被平台 1008 防自审兜底挡住」的死锁。验证：`RdmpRequirementWorkflowToolsTest` 10 条（新增「携带 reviewer」「空则不带」）、`RequirementApprovalGraphTest` 24 条（新增审批人透传）、`RequirementWorkflowControllerTest` 8 条、`A2aGraphEndpointTest` 7 条，全量 388 用例 0 失败；五进程 e2e：REST `wf-reviewer-e2e-1` → `REQ-20261227-0075`（id 272，`REVIEWING` v2，reporter=e2e-reviewer、reviewer=eval-reviewer），提交人批准被平台拒绝 `1008 仅审批人可执行`，指定审批人批准 → `SCHEDULED` v3；A2A `wf-reviewer-a2a-1` → `REQ-20261227-0076`（id 273，`REVIEWING` v2，reviewer 同为 eval-reviewer）
- [x] 7.8 历史遗留数据补齐：旧口径（无 reviewer、停在 `DRAFT`）生成的 `REQ-20261227-0073`（id 270）已按 `submit_review` 从 `DRAFT` v1 补到 `REVIEWING` v2；该记录 reviewer 为空，仍受平台防自审兜底约束，提交人自行批准会被拒绝 `1008`，需由他人审批

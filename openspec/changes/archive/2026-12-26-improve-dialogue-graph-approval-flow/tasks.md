# Tasks

## 1. 槽位 v2：按工具分域与来源标注

- [x] 1.1 把 `DialogueSlots` 升级为按工具分域的 v2 结构（`scopes` + `activeTool` + `lastCall`），保留 `fromJson` 对 v1 扁平结构的读取分支；验证：单测覆盖 v1 JSON 读入不丢消息、写回为 v2。
- [x] 1.2 改造 `AgentScopeDialogueRuntime.absorbArguments`：工具入参不再直接写字段，改为写入 `lastCall` 快照；用户原话抽取与实体解析产出的值才写入对应工具域并标来源；验证：单测断言"查询轮关键词不进审批域"。
- [x] 1.3 在运行时加内部参数白名单（`page`、`size`、`version` 等），禁止入槽；`factsOf` 只输出业务字段并区分 `inferred` 措辞；验证：单测断言摘要不含页码/版本号。
- [x] 1.4 实现"自由文本依据校验"：模型给的关键词、标题若在本轮输入与近 N 轮用户消息中无子串依据则不落槽；验证：单测用本轮对话原文（模型自造 `REQ-20261225-0003`）断言关键词不落槽。

## 2. 需求实体解析（编码 ⇄ 数字标识）

- [x] 2.1 新增 `RequirementReferenceResolver`，从本轮输入、近 N 轮用户消息与工具返回数据抽取 `REQ-\d{8}-\d{4}` 与数字标识，产出 `RESOLVED / NOT_FOUND / AMBIGUOUS`；验证：单测覆盖三种结果与"编码与数字标识冲突"。
- [x] 2.2 在 rdmp 侧给 U06 列表查询增加可选 `reqCode` 精确过滤（`RequirementController` 参数 + `RequirementService.page` 的 `eq` 条件），并在 `RdmpClient.page` 透传；验证：rdmp 单测断言"按编码命中 1 条""不存在返回 0 条""不传时行为不变"。
- [x] 2.3 扩展 `ToolFieldPolicy`：新增 `REQUIRED_RESOLVABLE`，`approve.id` / 新增 `reject.id` 用它，`missingUserFields` 在有解析结果时视为满足；验证：`FieldPolicyTest` 断言"编码已解析则不再判 id 缺失"。
- [x] 2.4 解析结果接入会话：`RESOLVED` 写入槽位并标注 `resolved` 来源，`NOT_FOUND`/`AMBIGUOUS` 生成候选或核对提示文案；验证：单测断言候选不超过 5 条且不自动执行写操作。
- [x] 2.5 补充 `RdmpClientTest` 的编码查询用例（传 `reqCode` 时请求参数正确、上游 404/错误码按 `ToolException` 上抛）；验证：`mvn -pl echannel-agent-runtime -Dtest=RdmpClientTest test` 通过。

## 3. 待办意图、纠正识别与追问抑制

- [x] 3.1 在会话属性新增 `dialogueIntent`，记录意图（QUERY/CREATE/APPROVE/REJECT/ANSWER）与已解析实体，缺参时保留意图；验证：单测断言"缺参一轮后意图仍在，下一轮补充后直接执行"。
- [x] 3.2 实现纠正话术识别（"上一步已经提交过了""刚才那条""就是它"）：命中后先执行只读核对再答复；验证：单测断言不再输出与上一轮相同的追问文案。
- [x] 3.3 实现重复追问抑制：同一字段第二次追问改走只读定位/候选清单/示例，禁止输出相同追问句；验证：单测断言连续两轮追问文案不同且第二轮带候选或示例。

## 4. 驳回能力与授权

- [x] 4.1 新增 `RequirementRejectTool`（`id`/`code`/`remark`/`version`），`remark` 空白时抛中文 `ToolException` 且不调上游；验证：`RequirementRejectToolTest` 覆盖"缺意见不流转""带意见流转到 REJECTED"。
- [x] 4.2 把工具登记进 `AgentScopeDialogueRuntime.DIALOGUE_TOOLS`、`ToolFieldPolicy` 与写授权清单，前端授权区新增独立的"驳回需求"勾选项（默认不勾选，与"审批需求"互不替代）；验证：目录断言测试 + 断言"仅勾审批时驳回被拒"，前端授权区三项人工核对。
- [x] 4.3 校准工具描述：approve 只用于通过、reject 只用于驳回且必须带意见，描述中不出现内部术语；验证：`DialoguePersona.forbiddenTerms()` 断言通过，人工复核描述文本。

## 5. 审批/驳回编排闭环

- [x] 5.1 新增 `RequirementReviewFlow`：`resolve → precheck（状态/version）→ execute → report`，预检查询结果不作为最终答复；验证：单测断言"一次请求内完成流转且答复为流转结果"。
- [x] 5.2 状态不满足前提、版本过期两类分支：不执行流转，返回当前状态与可行动作，版本过期时重新取版本并请用户确认后重试；验证：单测覆盖两条分支，断言上游未被调用或仅被调用一次。
- [x] 5.3 运行时收口：`invokeStream` 在编排完成后只输出流转结果，`lastRun` 为预检查询时不再走 `executed(...)` 的查询口径；验证：`AgentScopeDialogueRuntimeTest` 断言"预检查询不产生'查询到需求共 0 条'式结论"。

## 6. 降级续跑

- [x] 6.1 降级时写入 `pendingTurn`（原始输入、意图、`mayHaveWritten`），成功完成后清除；验证：单测断言降级后 `pendingTurn` 存在、正常完成后不存在。
- [x] 6.2 续跑词表（继续/重试/再来一次/接着）命中且有 `pendingTurn` 时重放原请求；无 `pendingTurn` 时说明当前没有待继续操作；验证：单测覆盖"有/无 pendingTurn"两条路径。
- [x] 6.3 `mayHaveWritten=true` 时重放前先只读核对目标需求状态，已流转则据实汇报；验证：单测用"上一轮审批中断"场景断言上游流转只发生一次。
- [x] 6.4 增加 `agent.dialogue.pending-turn.enabled` 与 `agent.dialogue.entity-resolution.enabled` 配置开关，默认开启；验证：`AgentPropertiesBindingTest` 覆盖默认值与关闭后行为回落。

## 7. 文案与能力清单

- [x] 7.1 新增 `CapabilityCatalog`，从 `ToolRegistry` 生成中文能力清单（含权限标记），`DialoguePersona.systemPrompt` 改用它；验证：单测断言清单包含"驳回需求"、不出现内部工具名。
- [x] 7.2 校准 `UserFacingText`：字段中文名、追问文案、降级提示补充"回复『继续』可重试"；验证：`UserFacingTextTest` 断言提示含续跑指引且不含内部键名。
- [x] 7.3 前端渲染调整：授权项三项、"已记下的信息"只渲染业务字段、`inferred` 值按"我理解为…"展示；验证：按本轮对话脚本在页面回放，截图核对无页码/版本号。

## 8. 图链路评审结论对齐

- [x] 8.1 `ApprovalWorkflowService.decide` 对 `REJECT` 空意见直接返回可读失败提示且不 `updateState`，流程仍停在中断点；验证：图单测断言"空意见后仍可再次提交决策"。
- [x] 8.2 `RequirementApprovalGraph.persist` 的驳回分支写入意见与 `STATUS_REJECTED`，`WorkflowView` 可回读驳回意见，且不落需求；验证：图单测断言无落库调用、意见可读。
- [x] 8.3 新增既有需求评审分支（`reqCode`/`id` 入口 → `review_precheck` → 意见生成 → 中断 → 流转），`RequirementWorkflowTools` 增补 `precheckExisting` 与 `transition`，`NodeToolPermissions` 仅对评审落库节点授予流转工具；本期一并实现，不拆后续；验证：图单测覆盖"REVIEWING 正常流转""非 REVIEWING 预检拒绝""版本过期"。
- [x] 8.4 `WorkflowView` 增加目标需求标识以区分新建与评审既有，两条链路共用 `ApprovalDecision` 与意见必填规则；验证：单测断言两类流程视图字段可区分且旧流程字段不变。

## 9. 集成回归与文档

- [x] 9.1 用本轮真实对话脚本（能力询问 → 高优先级查询 → 审批 → 驳回带意见 → "上一步已经提交过了" → 做审批 REQ-20261213-0006）在 `/chat` 与 `/chat/stream` 各回放一次；验证：两端输出一致，且不出现重复追问、0 条结论代替审批、内部参数。（已落地 `echannel-agent-app/src/test/.../DialogueReplayContractTest`：六轮脚本双端回放 + 逐轮 text/status 一致性断言，2 用例全绿）
- [x] 9.2 执行模块测试：`mvn -pl echannel-agent-rdmp,echannel-agent-runtime,echannel-agent-app,echannel-agent-graph test`；验证：全部通过（离线环境实际执行 `mvn -o -llr -pl <四模块> -am test`：rdmp 36 / runtime 124 / app 41 / graph 39，0 失败；期间修复 RequirementApiContractTest 分页 stub 未随 U06 七参重载对齐的问题）。
- [x] 9.3 更新 `docs/` 中对话能力与工具目录说明（四件套、意见必填、续跑方式），并核对 README 引用文件真实存在；验证：按文档逐步操作可复现。（`docs/ARCHITECTURE.md` 新增 §9.1.1「对话能力与工具目录」：四件套权限/意见必填/驳回独立授权、审批编排与追问抑制、预检查询不当结论、纠正话术只读核对、版本冲突待确认、续跑词与 mayHaveWritten 写前核对、槽位来源白名单；§9.2 更新为双链路双中断点与驳回空意见口径；§9.4 工具数改四件套；README 引用的 scripts/mysql/*、demo-up、e2e-smoke 文件均已核实存在）
- [x] 9.4 运行 `openspec validate improve-dialogue-graph-approval-flow --strict` 与主规格同步自检；验证：0 failed，主规格无 delta 节头残留。（change 严格校验通过；`openspec validate --specs --strict` 16/16、`--all --strict` 17/17 全绿；`openspec/specs/` 无 ADDED/CHANGED/REMOVED/RENAMED 残留；主规格驳回/四件套内容待 archive 时由 delta 正式同步）

## Workflow follow-up

- 归档本变更：先 `openspec archive improve-dialogue-graph-approval-flow`，再确认主规格 `agent-dialogue-memory-reasoning`、`rdmp-dialogue-tool-calling`、`graph-requirement-workflow`、`qa-conversation-copy` 已同步且无旧口径残留。
- 归档后按团队规约提交 Git，并在提交说明中引用本次对话缺陷编号。

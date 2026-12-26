# Design

## Context

动机见 `proposal.md`。影响设计的三条现状：

- 对话链路由 `AgentScopeDialogueRuntime` 承载 ReAct 循环，工具是 `DIALOGUE_TOOLS` 三件套；槽位 `DialogueSlots` 是 `(tool, fields, sources, missingFields)` 的扁平结构，`absorbArguments` 把每次工具调用的全部入参一律写成 `source=user` 并跨轮保留，`pendingFields` 只按槽位判缺失，不看会话历史。
- 本轮答复由"最后一次工具运行"决定：`AgentScopeDialogueRuntime.invokeStream` 在 `lastRun.ok()` 时直接 `executed(...)` 返回。因此审批前必然要做的预检查询会把"查询结果"当成最终答复，审批永远走不到。
- `RequirementApproveTool.Input.id` 是 `Long`，编码交给 Jackson 转换会失败；`RequirementQueryTool` 只把 `keyword` 透传给 U06 模糊查询，返回 0 条时摘要仍是"共 0 条"。
- 图链路 `RequirementApprovalGraph` 的 `persist` 节点对 `REJECT` 只置 `STATUS_REJECTED` 就结束，既不校验意见也不留痕；`ApprovalWorkflowService.decide` 对空意见不做拦截。图只覆盖"新建立项审批"，对话覆盖"既有需求评审"，两条链路结论口径不一致。
- RDMP 侧无需改动：`TransitionAction` 已有 `reject`（REVIEWING→REJECTED，reviewerOnly），U06/U07 均可用。

## Goals / Non-Goals

**Goals:**

- 让槽位成为"按工具分域、按来源可信"的结构，模型自造值与内部调用参数无法混入用户可见事实。
- 让"编码 ⇄ 数字标识"成为运行时能力，而不是要求用户提供数字 id。
- 让审批/驳回在一个意图内闭环，缺参不丢意图，纠正话术能触发核对。
- 让对话与图共享同一评审结论语义：意见必填、结论留痕、流转同一目标状态。

**Non-Goals:**

- 不改 RDMP 的流转状态机与接口契约（reject 已存在，仅补齐调用侧）。
- 不引入新的模型或图框架，不替换 AgentScope ReAct 与 Spring AI Alibaba Graph。
- 不做槽位/历史数据的批量迁移，只在读取时兼容旧格式。
- 不让助手在用户未明确表达时自动执行写操作（解析命中不等于授权）。

## Decisions

### D1 槽位升级为按工具分域，并引入来源可信度

`DialogueSlots` 升级为 v2：`Map<String, Scope> scopes`（key 为工具名），每个 `Scope` 持有 `fields` 与 `sources`；顶层保留 `activeTool`、`lastCall`（最近一次调用入参快照，仅内部使用）。字段来源取 `user`（用户原话抽取）、`resolved`（实体解析）、`inferred`（模型推断）三值，展示层只输出 `user`/`resolved`，`inferred` 以"我理解为…"措辞呈现。

规则：工具入参不再直接写 `fields`。用户原话抽取器与实体解析器产出的值才写 `fields`；`page/size/version` 等列入内部参数白名单，永不入 `fields`。模型给的关键词/标题若在本轮用户文本与近 N 轮历史中都找不到子串依据，丢弃不落槽。

替代方案：保留单表 + 黑名单过滤内部参数。只能挡住 `page`，挡不住"查询关键词污染审批轮"和"模型自造值被标成用户提供"，否决。

### D2 实体解析器：编码与数字标识统一为 `ResolvedReference`

先纠一处事实：U06 的 `keyword` 只做 `REQ_REQUIREMENT.TITLE.like(keyword)`（`RequirementService.page`），**按编码查询必然 0 条**——这正是本轮对话里"查询到需求共 0 条"的直接原因，也是原先"解析用 keyword 兜底"思路不可行的原因。因此需在 rdmp 侧给 U06 增加可选 `reqCode` 精确过滤（`eq`，不传则语义不变），再实现解析器。

新增 `RequirementReferenceResolver`（runtime/rdmp）：从本轮输入、近 N 轮用户消息、`ToolRunRecorder` 的返回数据中抽取 `REQ-\d{8}-\d{4}` 与纯数字；编码走 U06 `reqCode` 精确查询，数字直接走 U07 详情，产出 `ResolvedReference(id, reqCode, status, version, source)`。

三种结果显式区分：`RESOLVED` / `NOT_FOUND` / `AMBIGUOUS(candidates≤5)`。`NOT_FOUND` 与 `AMBIGUOUS` 直接映射到用户可读文案与"候选/核对"下一步，不再落到"请补充需求编号"。

替代方案：把编码直接透传给上游 transitions（U09 只接受路径里的数字 id，不可行）；要求用户自己提供数字 id（已被本轮对话证伪）；沿用 `keyword` 模糊匹配（只匹配标题，编码永远查不到，否决）。

### D3 待办意图与未完成轮次

会话属性新增两个键：`dialogueIntent`（QUERY/CREATE/APPROVE/REJECT/ANSWER + 已解析实体）与 `pendingTurn`（原始输入、意图、降级原因、`mayHaveWritten`）。写入点只有一个：`ChatTurnOrchestrator.finish` 之后的记忆回写，运行时只负责产出。

- 缺参时不丢意图：`missingFields` 只影响本轮答复，不改写意图。
- 纠正话术（"上一步已经提交过了""刚才那条""就是它"）先触发只读核对，再据实答复。
- 降级时写 `pendingTurn`；下一轮输入命中续跑词表（继续/重试/再来一次/接着）时用 `pendingTurn.input` 重建请求，`mayHaveWritten=true` 时先只读核对。

替代方案：把意图塞进 `DialogueSlots.tool`。该字段语义是"最后执行的工具"，会被每次工具调用覆盖，无法表达"想做但还没做"，否决。

### D4 审批/驳回落成显式编排，而不是依赖模型多步迭代

新增 `RequirementReviewFlow`（runtime/rdmp），按 `resolve → precheck → execute → report` 四步执行，仅在以下条件满足时启动：会话意图为 APPROVE/REJECT，或模型本轮首次调用 approve/reject。预检结果回填到工具上下文后继续执行，最终只以"流转结果"作为 `executed` 答复；`precheck` 的查询结果不再作为最终答复。

不满足前提（不在 REVIEWING、版本过期）时不执行，返回"当前状态 + 可行动作"，并把意图保留在会话里等用户确认。

替代方案：靠提示词让模型自己多步调用。实测模型在查询返回 0 条后即停止，且 `lastRun` 语义会截断流程，否决。

### D5 驳回工具与字段策略

新增 `RequirementRejectTool`（Input: `Long id`、`String code`、`String remark`、`Integer version`），调用 `RdmpClient.transition(id, new TransitionRequest("reject", remark, version))`；`remark` 空白时抛 `ToolException` 中文提示，不发起上游调用。`DIALOGUE_TOOLS` 扩为四件，`ToolFieldPolicy` 增加：

- `rdmp_requirement_reject`: `remark` = `REQUIRED_USER`，`id` = `REQUIRED_RESOLVABLE`（新增枚举值，可由 D2 解析结果满足），`code`/`version` = `OPTIONAL`。
- `rdmp_requirement_approve`: `id` 由 `REQUIRED_USER` 调整为 `REQUIRED_RESOLVABLE`，`code` 新增为 `OPTIONAL`。

`missingUserFields` 判定时，`REQUIRED_RESOLVABLE` 字段若 `ResolvedReference` 已存在即视为满足，避免"用户已给出编码仍被追问 id"。

替代方案：把 `id` 改成 String 让模型传编码。破坏既有强类型校验与上游契约，且把解析职责推给模型，否决。

### D6 能力清单单一来源

`DialoguePersona` 只保留身份、语气、诚实原则与结构约束；能力清单由新的 `CapabilityCatalog` 从 `ToolRegistry` 的 name/description/permission 生成（中文动作名 + 是否需授权），拼进 systemPrompt。"你能做什么"的回答因此永远与注册表一致，工具增减不需要改文案。

替代方案：继续在 persona 里写死能力范围。与工具集漂移就是本次问题的直接成因，否决。

### D7 图链路：驳回留痕 + 既有需求评审分支

- `ApprovalWorkflowService.decide`：`REJECT` 且意见空白时直接返回带 `failure` 的视图，不 `updateState`，checkpoint 保持可再次决策（不新增状态枚举，避免状态机膨胀）。
- `RequirementApprovalGraph.persist`：`REJECT` 分支写入 `DECIDED_OPINION` 与 `STATUS_REJECTED`，`WorkflowView.approvalOpinion` 回读该意见，形成留痕；仍不落需求。
- 新增既有需求评审分支：状态里存在 `reqCode`/`id` 时走 `review_submit → review_precheck → approval_opinion → review_persist`；`RequirementWorkflowTools` 增加 `precheckExisting` 与 `transition`，`NodeToolPermissions` 增加 `TOOL_TRANSITION` 并只授予 `review_persist`。`WorkflowView` 增加 `targetRequirement` 字段区分"新建"与"评审既有"。
- 两条链路共用 `ApprovalDecision` 与意见必填规则，防止再次出现"对话说支持、图说不支持"。

替代方案：为既有需求另建一张图。状态键、中断点、幂等口径都要复制一份，长期必然漂移，否决。

### D8 兼容与开关

- `DialogueSlots.fromJson` 读 v1 时把旧 `fields` 归入旧 `tool` 对应的域（`tool` 为空则整表丢弃并在日志留一条 `slots.v1.dropped`）；写回一律 v2。
- 新增配置开关 `agent.dialogue.entity-resolution.enabled` 与 `agent.dialogue.pending-turn.enabled`，默认 `true`，关闭即回到旧行为，用于灰度与回退。
- 图新增状态键只增不改，旧 checkpoint 缺新键时按"新建"分支走原链路。

## Risks / Trade-offs

- [U06 新增 `reqCode` 条件若被误实现为模糊匹配] → 单测断言"编码前缀不命中"，并由 `rdmp-requirement-management` 的 delta 场景兜住。
- [解析命中被误当成用户同意] → 写操作仍要求本轮显式动作表达 + `allowedTools` 授权；缺任一条只做预检并请用户确认。驳回按独立授权项处理：只勾"审批需求"时不得执行驳回（已按要求确认）。
- [降级重放造成重复写入] → `pendingTurn.mayHaveWritten` 时先只读核对状态；同一实体已流转则据实汇报，不再执行。
- [槽位 v2 升级导致历史会话读不出] → 保留 v1 读取分支，写入统一 v2；灰度期可用开关回退。
- [图新增分支让 checkpoint 结构变复杂] → 只增状态键、不删不改；`WorkflowView` 用可空字段区分分支，旧流程视图不出现新字段。
- [追问抑制可能被理解为"系统不再问"] → 抑制只作用于"同一字段第二次起"的文案与策略，缺参仍需用户补，且候选清单本身要求用户确认。

## Migration Plan

1. 槽位 v2 与来源标注（含 v1 兼容读取）→ 单测覆盖旧 JSON。
2. rdmp U06 增加可选 `reqCode` 精确过滤 + `RdmpClient` 传参 → rdmp 单测与 `RdmpClientTest` 双向覆盖"命中/不命中/不传不变"。
3. 实体解析器 + `REQUIRED_RESOLVABLE` 字段策略 → 单测覆盖 RESOLVED / NOT_FOUND / AMBIGUOUS。
4. 待办意图与降级续跑 → 集成测试覆盖"降级 → 继续 → 重放"。
5. 驳回工具 + 独立授权项 + 前端勾选项 → 端到端覆盖"只授审批时驳回被拒""带意见驳回成功"。
6. 图驳回留痕与意见校验 → 图单测覆盖"空意见停留""重复驳回幂等"。
7. 图既有需求评审分支（本期实现，非后续）→ 图单测覆盖"非 REVIEWING 拒绝""版本过期""通过/驳回流转"。
8. 文案与能力清单改造 → 断言"你能做什么"包含驳回、且不含内部参数。
9. 回归：`/chat` 与 `/chat/stream` 两条入口用同一组会话脚本回放本轮对话。

回退：任一步出问题按开关关闭对应能力（D8），行为回到变更前，已写入的槽位 v2 仍可被旧逻辑按空槽位处理。U06 新增参数为可选，回退时可直接停止传参，不影响既有调用方。

## Confirmed Decisions

- 2026-12-26 用户确认：驳回作为独立写授权项（与审批互不替代）。
- 2026-12-26 用户确认：图侧「既有需求评审」分支纳入本期范围，不拆分为后续变更。

## Open Questions

无。原先关于 U06 是否支持按编码精确过滤的疑问已核实：不支持（`keyword` 仅对标题 LIKE），方案改为在 U06 增加可选 `reqCode` 精确过滤，不依赖上游现有行为。

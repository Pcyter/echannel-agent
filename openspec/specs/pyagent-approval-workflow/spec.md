# pyagent-approval-workflow Specification

## Purpose

定义 Python 侧审批工作流的对外行为契约：基于 LangGraph 1.x `StateGraph` 的 NEW/EXISTING 双链审批流程、`interrupt_before` HITL 与 SQLite checkpoint 重启安全、委托只读分析（A2A 任务协议与失败分类）、persist 后行为、工作流查看器（mermaid/plantuml + 轨迹，永不推进流程）。与 `openspec/specs/` 下既有主规范冲突时，以既有主规范为准。

## Requirements

### Requirement: 审批工作流双链与节点许可

系统 SHALL 用 LangGraph `StateGraph` 实现两条审批链：
- NEW 链：`submit → analyze → approval_opinion → [interrupt_before persist] → persist`
- EXISTING 链：`submit(mode=existing) → review_precheck → approval_opinion → [interrupt_before review_persist] → review_persist`

状态键名与取值 SHALL 与既有契约对齐（`workflowId/title/description/priority/missingFields/analysis/analysisSummary/delegatedTaskId/userId/reviewer/approvalOpinion/decision/decidedOpinion/requirementId/targetRequirementId/targetReqCode/reviewMode/targetStatus/targetVersion/expectedVersion/traceId/status/failure`）。NEW 链提交时 `title`、`description`、`reviewer` 缺失 SHALL 拒绝提交、**不创建流程实例与中断点**（REST 返回可读 400）；EXISTING 链需提供 `requirementId` 或 `reqCode`，审批人由数据面按既有规则判定（流程不重复登记）；节点异常 SHALL 路由到 `FAILED` 并保留可读错误原因、不进入 interrupt；需要补充信息时 SHALL 路由到 `NEEDS_INPUT` 并等待补全。节点 MUST 经受控工具面（MCP 工具绑定）访问 RDMP 业务能力并校验节点工具许可（审批/落库/流转工具不可绕过），状态按 replace 语义而不是追加。

#### Scenario: 缺少评审人

- **WHEN** NEW 链提交时未指定 `reviewer`（REST 或服务层）
- **THEN** 提交被拒绝（400 可读中文），不创建流程实例、不产生中断点、不写入数据库

#### Scenario: 分析节点失败

- **WHEN** `analyze` 节点抛异常
- **THEN** 工作流路由到 `FAILED`，保留可读错误原因，不进入 interrupt

#### Scenario: 双链条件路由

- **WHEN** 提交 `mode=new` 与 `mode=existing` 的请求
- **THEN** 前者经 `analyze` 节点、后者经 `review_precheck` 节点，随后都进入 `approval_opinion`

### Requirement: HITL interrupt 与决策

系统 SHALL 在 `approval_opinion` 之后、落库/流转节点之前中断等待人工决策（`APPROVE`/`MODIFY`/`REJECT`）；中断以 `interrupt_before(persist, review_persist)` 声明，以快照 `next` 指向待执行节点判定当前处于挂起态。`REJECT` SHALL 必须填写非空意见（空白视为缺失），否则返回参数错误（HTTP 400）且工作流保持中断。决策提交的 `X-User-Id` SHALL 通过校验：NEW 模式下必须等于快照中的 `reviewer`（去除首尾空白后相等），EXISTING 模式下仅要求非空；不匹配或缺失时 SHALL 拒绝决策、不产生任何写入并保持中断状态。`MODIFY` SHALL 按修改后的意见落库；重复提交同一决策/重复驳回 SHALL 返回既有状态与既有结果、不产生第二条审批记录。非法决策值 SHALL 返回 HTTP 400（`WorkflowView.status="INVALID_DECISION"`）。`X-Trace-Id` SHALL 透传到快照并用于追踪。提交/决策端点的响应体 SHALL 为 `WorkflowView` 直接形态（非 `ApiResponse` 信封）。

#### Scenario: 拒绝必须填意见

- **WHEN** 决策为 `REJECT` 且 `opinion` 为空或仅空白
- **THEN** 系统返回参数错误（HTTP 400），工作流保持中断

#### Scenario: 身份不匹配

- **WHEN** 决策提交者 `X-User-Id` 与快照 `reviewer` 不一致
- **THEN** 系统拒绝决策、零写入，工作流保持中断

#### Scenario: 模式透传意见

- **WHEN** 审批人选择 `MODIFY` 并填写修改后的意见
- **THEN** 后续落库使用修改后的意见，快照中的 `decidedOpinion` 可查

#### Scenario: 重复决策幂等

- **WHEN** 审批人对同一 `workflowId` 重复提交相同的批准决策
- **THEN** 系统返回既有结果，不再次写入需求、不产生第二条审批记录

### Requirement: Checkpoint 重启安全

工作流实例 SHALL 每节点落 checkpoint（LangGraph checkpointer，默认 `SqliteSaver`，Postgres 可选；内存 saver 仅用于单测），`thread_id` 为 `workflowId`（缺省 `wf-<uuid>`）。进程重启后 SHALL 可从最后 checkpoint 恢复同一 `workflowId` 到中断点并等待人工决策。对同一 `workflowId` 重复 `submit` SHALL 幂等返回原实例状态、不产生第二实例。checkpoint 数据与本轮 `traceId` 一并持久化，恢复后的日志追踪仍可串起全链。

#### Scenario: 重启后恢复

- **WHEN** 进程在 `approval_opinion` 节点后中断
- **THEN** 重启后同一 `workflowId` 恢复到中断点，等待人工决策

#### Scenario: 幂等再提交

- **WHEN** 对同一 `workflowId` 重复 `submit`
- **THEN** 系统返回原实例状态，不产生第二实例

### Requirement: 委托只读分析

`analyze`/`review_precheck` 节点 SHALL 通过 A2A-1.0 风格任务协议委托问答服务做只读分析，任务 id 为确定性的 `a2a-analyze-<workflowId>`（超过 100 字符时取 SHA-256 前 32 位十六进制），`sessionId` 为 `wf-<workflowId>`，`allowedTools` 为空串（只读边界）。系统 SHALL 先 `GetTask` 再 `SendMessage`：命中非 `failed` 的既有任务（`working` 或终态）SHALL 直接复用结果、不重发；随后轮询 `GetTask` 直到终态（总预算默认 120 秒，间隔 10–200 毫秒）。失败分类 SHALL 为 `timeout`/`unreachable`（附状态码）/`unavailable`/`auth-required`，每类有独立可读中文消息，且 MUST NOT 把超时表述为不可达。`delegate-enabled=false` 时 SHALL 回退到本地只读工具完成分析、不产生任何外部调用。委托结果 SHALL 解析为结构化产物（`摘要`/`风险点`/`建议` → `analysis{status,summary,risks,suggestions,taskId}`）；状态映射：`NEEDS_CLARIFICATION`→`input-required`、授权拒绝→`auth-required`、`DEGRADED` 且非授权→`failed`、其余→`completed`；产物缺失/不可解析 SHALL 归类为产物不可用并保留任务关联信息供排查。委托全程 SHALL 只读、零写入。

#### Scenario: 任务复用

- **WHEN** 同一 `workflowId` 的 `analyze` 节点被重放
- **THEN** 系统先 `GetTask`，命中非 `failed` 任务则直接复用结果，不重发 `SendMessage`

#### Scenario: 委托关闭回退

- **WHEN** 配置 `delegate-enabled=false`
- **THEN** 分析节点使用本地只读工具完成，不产生 A2A 任务

#### Scenario: 失败分类文案

- **WHEN** 委托客户端线程超时、连接失败（上游 5xx）或返回非 JSON
- **THEN** 分别产出超时（任务已保留、可重试取回）、暂不可达（附状态码）与暂不可用的独立可读消息；超时不被表述为不可达

#### Scenario: 结构化产物解析

- **WHEN** 问答服务返回含「摘要/风险点/建议」的 Markdown 分析结果
- **THEN** 解析为结构化 `analysis` 写入流程快照；产物为空或不可解析时不伪造内容，归类为产物不可用

### Requirement: Persist 后行为

NEW 链 persist SHALL 以 `DRAFT` + 审批意见落库：决策为 `APPROVE` 使用生成的审批意见、`MODIFY` 使用修改后的意见、`REJECT` 不落库（状态 `REJECTED`）；意见为空时进入 `FAILED`。需求创建成功后 SHALL 追加审批意见评论，并依据 `submit-after-persist` 配置处理：`submit-review`（默认）自动调用 `submit_review` 使需求进入 `REVIEWING`，`none` 时保持 `DRAFT` 等待人工提交。EXISTING 链 persist SHALL 通过平台 `TRANSITION` 推进原需求：`REJECT` → `reject`，其余（含 `MODIFY`）→ `approve`，携带当前 `version`；版本冲突按可读失败返回。落库或流转失败 SHALL 诚实降级为可读中文（如「需求已创建但未能进入评审：...」），MUST NOT 暴露异常类名、堆栈或内部地址；幂等与重复提交由 checkpoint 快照与平台乐观锁共同保证。

#### Scenario: 自动提交评审

- **WHEN** `submit-after-persist=submit-review` 且 NEW 链 persist 成功
- **THEN** 系统自动调用 `submit-review`，需求进入 `REVIEWING`

#### Scenario: 不自动提交

- **WHEN** `submit-after-persist=none`
- **THEN** 需求保持 `DRAFT`，等待人工 `submit-review`

#### Scenario: 既有需求评审通过

- **WHEN** EXISTING 链决策为 `APPROVE` 且 persist 成功
- **THEN** 平台对原需求执行 `approve` 流转，状态变为 `SCHEDULED`，不复制需求

### Requirement: 工作流查看器

系统 SHALL 提供只读查看接口：`GET /api/v1/workflows/debug/diagram`（支持 `type=mermaid` 与 `type=plantuml` 两种表示；返回文本须与当前实际运行的流程定义一致，含全部节点、条件分支与人工中断位置；PlantUML 由 Python 侧自行导出）与 `GET /api/v1/workflows/debug/trace/{workflowId}`（返回该实例已保存的检查点轨迹，按时间正序；每步包含所处节点、下一步节点与状态快照；需求分析步骤呈现委托状态与中文分析摘要）。查看操作 SHALL NEVER 推进流程、写入检查点、修改需求或审批数据，也不触发委托调用；同一实例重复查看返回一致结果。对不存在的实例，轨迹接口 SHALL 返回空轨迹而非错误（HTTP 200、`data` 为空轨迹列表）；结构图生成失败时 SHALL 返回可读中文说明与 `traceId`、不暴露堆栈。查看接口 SHALL 沿用 `ApiResponse` 信封与 `traceId` 透传口径，流程文本/轨迹作为 `data` 字段返回。

#### Scenario: 查看不存在实例

- **WHEN** 查询一个从未提交过的 `workflowId`
- **THEN** 返回空轨迹（不返回错误码与错误提示）

#### Scenario: 查看器不推进

- **WHEN** 对中断态工作流调用查看器
- **THEN** 返回当前状态快照，工作流不进入下一节点，重复查看结果一致

#### Scenario: 结构图中条件分支可见

- **WHEN** 以 Mermaid 或 PlantUML 请求结构图
- **THEN** 返回文本包含「待补充」「失败」两条条件出口与人工中断位置，可被对应渲染器解析

#### Scenario: 轨迹含委托摘要

- **WHEN** 查询一个已完成或失败于需求分析委托的实例轨迹
- **THEN** 需求分析步骤的状态快照中可见委托状态与中文摘要或可读失败摘要，不暴露异常类名或内部地址

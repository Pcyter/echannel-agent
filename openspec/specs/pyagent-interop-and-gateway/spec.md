# pyagent-interop-and-gateway Specification

## Purpose

定义 Python 侧服务互联协议与网关的对外行为契约：A2A 1.0 JSON-RPC（AgentCard/SendMessage/GetTask/落盘/透传再校验/错误码）、AG-UI SSE 事件流帧与写确认、单进程双端口入口与 StripPrefix 路由、fail-fast 令牌桶限流（429 无 data、日志闸门）、`X-Trace-Id`/`X-User-Id` 传播、可观测性端点与日志事件。与 `openspec/specs/` 下既有主规范冲突时，以既有主规范为准。

## Requirements

### Requirement: A2A 1.0 JSON-RPC 与 AgentCard

系统 SHALL 实现 A2A 1.0 JSON-RPC 协议（不依赖 SDK），提供 `POST /a2a` 的 `SendMessage` 与 `GetTask` 两个方法。AgentCard 发布在 `/.well-known/agent-card.json`，按前缀区分两份：runtime（`name=echannel-agent-runtime`、`version=1.0.0`、`protocolVersion=1.0`、`supportedInterfaces` 含 JSONRPC 1.0 与 `rpcUrl`、`capabilities{streaming:true, stateTransitionHistory:true}`、skills `dialogue_qa` 与 `requirement_analysis`、input/output `text/plain`）；graph（`name=echannel-agent-graph`、`version=1.0.0`、`capabilities.streaming=false`、skill `requirement_approval_workflow`、输入 `text/plain,application/json`、输出 `application/json`）；裸路径与裸 `/.well-known/agent-card.json` SHALL 合并为一份（skills 取并集，`/a2a` 按请求参数路由：`analysisMode=requirement_analysis` 走 runtime 分析，`workflowId`/`action` 走 graph 工作流）。所有 A2A 请求 MUST 携带 `X-User-Id`（缺失返回 JSON-RPC 错误 `-32002`）；`protocolVersion` 不等于 `1.0` SHALL 返回 `-32001`；参数错误返回 `-32602`；未知方法 `-32601`；解析失败 `-32700`；内部错误 `-32603`；以上错误均以 HTTP 200 承载（JSON-RPC 2.0 语义）。请求头 `X-Trace-Id`、`X-Task-Id`、`X-Allowed-Tools` SHALL 透传；接收侧 SHALL 再次校验（缺身份或未授权写使用 `-32002` 语义），两侧默认拒绝写操作。

#### Scenario: 任务轮询

- **WHEN** `SendMessage` 返回 `state=working`
- **THEN** 客户端轮询 `GetTask` 直到 `completed`/`failed`/`auth-required`/`input-required`

#### Scenario: 身份透传再校验

- **WHEN** 接收侧收到的请求缺少 `X-User-Id` 或与本地校验不一致
- **THEN** 接收侧拒绝并返回 JSON-RPC 错误（`-32002`），不执行任务

#### Scenario: 协议版本不符

- **WHEN** `SendMessage` 携带 `protocolVersion=0.9`
- **THEN** 返回 HTTP 200，`error.code == -32001`

#### Scenario: 查询不存在的任务

- **WHEN** `GetTask` 的 `params.id` 不存在
- **THEN** 返回 HTTP 200，`error.code == -32602`，消息为可读中文

#### Scenario: AgentCard 内容

- **WHEN** 分别请求 runtime 与 graph 前缀下的 `/.well-known/agent-card.json`
- **THEN** 均返回 HTTP 200 与 `protocolVersion=="1.0"`，`name` 分别为 `echannel-agent-runtime` 与 `echannel-agent-graph`，skills 与各自职责一致

### Requirement: A2A 任务生命周期与执行语义

runtime `SendMessage` SHALL 要求 `params.message`（缺失 `-32602`），`taskId` 取值优先级为 `params.taskId > X-Task-Id > a2a-<uuid>`。当 `analysisMode=requirement_analysis` 时 SHALL 走异步委托：先登记 `working` 并立即返回任务 id/状态，后台执行，终态落盘到 `./data/a2a-tasks/<taskId>.json`（目录以连字符 `a2a-tasks` 为准，文件名取 `taskId` 安全化后截断 120 字符再追加 `.json`，内容为 `TaskSnapshot{id,contextId,state,text,metadata}`；仅终态落盘，`working` 只存内存）；同一 `taskId` 的既有非 `failed` 任务 SHALL 被复用（不重复执行），`failed` 允许重新发送。普通对话 SHALL 同步执行，同一 `taskId` 已有 `completed`/`input-required` 任务直接复用结果。任务状态映射：`NEEDS_CLARIFICATION→input-required`、授权拒绝（降级原因含 `ToolNotAllowed` 或「授权」）→`auth-required`、`DEGRADED` 且非授权→`failed`、其余→`completed`；降级且输出为空/未完成时文本为可读中文（`问答服务暂不可用，请稍后重试`）；委托分析结果写入 `metadata.analysis={status,summary,risks,suggestions,taskId}`（状态 `COMPLETED/NEEDS_CLARIFICATION/AUTHORIZATION_REQUIRED/DEGRADED`）。graph `SendMessage` SHALL 支持提交（`params.workflowId` 缺省用 `taskId` 或 `wf-<uuid>`；`mode=existing` 需 `requirementId|reqCode`；`title` 为空时以 `message.parts[].text` 兜底）与 `action=decide`（调决策；`APPROVE`/`MODIFY` 要求 `X-Allowed-Tools` 含 `rdmp_requirement_persist`，`REJECT` 不需授权）；graph workflow 状态映射 task state：`PERSISTED/REJECTED→completed`、`FAILED→failed`、其余→`input-required`；`metadata` 含 `workflowId/status/reviewMode/targetRequirementId/targetReqCode/requirementId/approvalOpinion/failure/traceId`。

#### Scenario: runtime 异步委托

- **WHEN** 对 runtime 的 `/a2a` 发送 `analysisMode=requirement_analysis` 的 `SendMessage`
- **THEN** 立即返回任务（`state=working`），后台完成后 `GetTask` 返回终态与 `metadata.analysis`，且落盘文件位于 `./data/a2a-tasks/`

#### Scenario: 任务复用

- **WHEN** 同一 `taskId` 的非 `failed` 任务已存在，再次 `SendMessage`
- **THEN** 直接返回既有任务状态/结果，不重复执行

#### Scenario: graph 决策需写授权

- **WHEN** graph `/a2a` 的 `action=decide` 为 `APPROVE` 但 `X-Allowed-Tools` 不含 `rdmp_requirement_persist`
- **THEN** 拒绝决策并返回授权语义错误；`REJECT` 决策不需该授权即可执行

#### Scenario: 任务状态映射

- **WHEN** runtime 委托分析因授权被拒而结束
- **THEN** `GetTask` 返回 `state=auth-required`，`metadata.analysis.status=AUTHORIZATION_REQUIRED`

### Requirement: 委托客户端与失败分类

委托客户端 SHALL 先 `discover()` 校验对端 AgentCard：`protocolVersion==1.0`、skills 含 `requirement_analysis`、`supportedInterfaces` 含 `JSONRPC+1.0`；随后 `GetTask`（任务存在且无错、state 非空且非 `failed` 则复用）、`SendMessage`、轮询 `GetTask` 直到终态。请求 SHALL 透传 `X-User-Id`/`X-Trace-Id`/`X-Task-Id`/`X-Allowed-Tools`；非 200 响应 SHALL 归类为 `UNREACHABLE` 并保留状态码；传输异常 SHALL 分类为 `TIMEOUT`（请求超时）、`UNREACHABLE`（连接失败/未知主机/非 JSON 响应）、`UNAVAILABLE`（其它/JSON 解析失败）。三类失败与 `auth-required` SHALL 各有独立可读消息，且 MUST NOT 把超时表述为不可达。

#### Scenario: 超时与不可达文案区分

- **WHEN** 委托请求因读超时失败，另一次因连接被拒失败
- **THEN** 前者提示「需求分析超时，任务已保留，可重试取回」，后者提示「需求分析服务暂不可达（状态码 ...）」，两者不同

### Requirement: AG-UI 事件流

系统 SHALL 提供 `POST /agui` SSE 端点（超时 210 秒），SSE 的 `event` 名等于帧 `type`，`data` 为 `AguiEvent{type,threadId,runId,messageId,delta,name,value,outcome}` 的紧凑 JSON。流 SHALL 以 `RUN_STARTED` 开始；思考阶段每个阶段事件输出 4 帧：`REASONING_MESSAGE_START`/`REASONING_MESSAGE_CONTENT`/`REASONING_MESSAGE_END`（`messageId="reasoning-<seq>"`，`delta` 为中文摘要）与 `CUSTOM`（`name="phase"`，`value={phase,seq}`）；回复阶段输出 `TOOL_CALL_START`、`TOOL_CALL_END`、`TEXT_MESSAGE_START`/`TEXT_MESSAGE_CONTENT`/`TEXT_MESSAGE_END`（`messageId="msg-<runId>"`，`delta` 为整段文本）与 `RUN_FINISHED`。`RUN_FINISHED.outcome` SHALL 为 `{status: completed|interrupted|failed, traceId, interrupts[], resume[]}`（`resume[]` 在 interrupted 时给出模板）。写操作确认 SHALL 通过 `outcome.interrupts[]` 发出（元素 `{interruptId: threadId+"-write-confirm", phase:"confirm_write", prompt, options:["APPROVE","REJECT"]}`），触发条件为降级原因含「授权」或 `status==NEEDS_CLARIFICATION && clarification.prompt` 含「授权」；同一 `threadId` 的后续请求以 `resume[]` 恢复：`decision=="REJECT"` 返回「已取消本次操作，未写入任何数据」（降级原因「用户驳回」），否则以授权写工具 `[rdmp_requirement_create, rdmp_requirement_approve]` 重跑原 `message`。异常 SHALL 以 `RUN_ERROR` 帧结束（`delta="问答服务暂不可用，请稍后重试"`，`outcome={traceId}`）。请求体为 `{threadId, runId, message, resume[], value}`（threadId/runId 缺省生成 UUID）；状态 SHALL 按 `threadId` 隔离、并行会话不串；用户可见帧 SHALL 只含中文摘要，MUST NOT 暴露系统提示词、内部字段或敏感原文；原始 SSE 文本 MUST 含紧凑字面量 `"status":"completed"` 与 `"traceId"`。

#### Scenario: 写操作中断

- **WHEN** agent 触发写工具且未授权
- **THEN** 流以 `RUN_FINISHED` 结束，`outcome.status=interrupted`，`outcome.interrupts[]` 含写操作描述（`interruptId=threadId+"-write-confirm"`，options 为 APPROVE/REJECT），客户端可用同 `threadId` 的 `resume[]` 恢复

#### Scenario: 恢复驳回

- **WHEN** 客户端以同一 `threadId` 发送 `resume[{decision:"REJECT"}]`
- **THEN** 回复为「已取消本次操作，未写入任何数据」，不产生写入

#### Scenario: 线程隔离

- **WHEN** 两个不同 `threadId` 的 AG-UI 会话并发运行
- **THEN** 各自的事件流、interrupts 与恢复互不串扰

### Requirement: 单进程双端口入口与路由

系统 SHALL 以单进程提供两个端口：**9080 网关入口**与 **9081 内部直连**。网关 SHALL 匹配 `/api/rdmp/**`、`/api/agent/**`、`/api/graph/**`、`/api/runtime/**` 四个前缀（均带前导 `/`）并按 `StripPrefix=2` 语义转发到内部逻辑路由；未匹配的 `/api/**` 请求 SHALL 返回 404 并记录 `gateway.route.miss`（不产生 `gateway.route`）；网关自有 `/actuator/health` SHALL 正常返回且不受限流影响。内部直连（9081）SHALL 接受带前缀路径（用于评测 `--base` 等直连）与裸路径（`/api/v1/**`、`/actuator/health`、`/a2a`、`/agui`、`/.well-known/agent-card.json`），且 MUST NOT 经过令牌桶限流或网关 CORS 处理。A2A 与 AgentCard 按前缀区分（`/api/graph/a2a` 与 `/api/runtime/a2a`），裸路径合并为一份（见 A2A 条款）。CORS SHALL 按请求 `Origin` 回显 `Access-Control-Allow-Origin`（MUST NOT 返回 `*`）、暴露 `X-Trace-Id`、允许 GET/POST/PUT/PATCH/DELETE/OPTIONS 与请求头 `*`、`allow_credentials=true`。路由配置与上游前缀可经环境变量覆盖；未命中路径的响应体 SHALL NOT 包含异常类名或堆栈。

#### Scenario: 网关前缀路由

- **WHEN** 请求 `GET /api/rdmp/api/v1/requirements?size=1`、`GET /api/agent/actuator/health` 与 `GET /api/graph/actuator/health`
- **THEN** 均按剥前缀后转发成功，返回 200 且信封/健康结构与内部一致

#### Scenario: 未匹配前缀

- **WHEN** 请求 `GET /api/unknown/api/v1/x`
- **THEN** 返回 404 信封，日志记 `gateway.route.miss`，无 `gateway.route`

#### Scenario: 直连不限流

- **WHEN** 通过 9081 直连前缀发送超过每秒 5 个请求
- **THEN** 不因限流返回 429（直连不经过令牌桶）

#### Scenario: CORS 不回星号

- **WHEN** 带 `Origin: http://evil.example.com` 请求网关
- **THEN** 响应头 `Access-Control-Allow-Origin` 不包含 `*`

### Requirement: 令牌桶限流

网关 SHALL 对 `/api/agent/**`、`/api/graph/**`、`/api/runtime/**` 三个前缀的请求实施全实例共享的 fail-fast 令牌桶限流：默认容量 10、每秒补充 5 个令牌（阈值可配置、重启生效），三前缀 MUST 共用同一个桶、SHALL NOT 按前缀分别计数；`/api/rdmp/**` 与 `/actuator/health` 以及其它路径 MUST NOT 受令牌桶影响；`OPTIONS` 预检 SHALL 放行且不消耗令牌。未取到令牌的请求 SHALL 不转发至上游，直接返回 HTTP 429 与 JSON 响应体 `{code:4290, message:"请求过于频繁，请稍后再试", traceId}`（无 `data` 字段，`traceId` 与响应头一致）。被拒请求 SHALL 各产生一条 `WARN` 日志，事件名 `gateway.rate-limit.rejected`，含 `rule`、限流键（请求所属路由前缀）、来源客户端 IP、请求方法、请求路径、状态码 429 与业务码 4290（`traceId` 与响应体一致），且 MUST NOT 产生 `gateway.route`。同一自然秒内的 `gateway.rate-limit.rejected` 记录数 SHALL 不超过配置上限 `log-max-per-second`（默认 20，`0` 表示不限）；超出上限的部分仅计数，并在该秒结束后补一条 `gateway.rate-limit.rejected.summary`（含 `suppressed=N` 与 `count=M`）。

#### Scenario: 超限拒绝

- **WHEN** agent 前缀 1 秒内到达 15 个请求（超过容量 10 且令牌未及补充）
- **THEN** 未取到令牌的请求返回 429 与 `{code:4290, message:"请求过于频繁，请稍后再试", traceId}`，不转发至上游

#### Scenario: Graph 与 Runtime 与 Agent 同桶

- **WHEN** `/api/agent/**` 已耗尽桶内令牌，紧接着请求 `/api/graph/**` 与 `/api/runtime/**`
- **THEN** 两者均被拒绝（同一令牌桶），返回 429；此后 `/api/rdmp/**` 仍正常转发

#### Scenario: 限流日志每秒闸门

- **WHEN** 某秒内有 50 次拒绝且上限为 20
- **THEN** 该秒内 `gateway.rate-limit.rejected` 恰好 20 条，另有一条 `gateway.rate-limit.rejected.summary` 含 `suppressed=30`

#### Scenario: 阈值可配置

- **WHEN** 将令牌补充速率与桶容量调小并重启网关
- **THEN** 同样的请求序列中更多请求被 429 拒绝

### Requirement: Trace 与用户标识传播

所有服务入口 SHALL 在缺失时生成或透传 `X-Trace-Id`：网关生成 32 位无横线十六进制 UUID（逻辑服务兜底生成带横线 UUID），写入上下文并经 `contextvars` 传播到日志与依赖，响应头回写同一值，请求结束后在 `finally` 语义下清理；入站请求携带时 MUST 透传而非另造。`X-User-Id` SHALL 只透传不生成（逻辑服务缺省 `anonymous`）。出站调用（RDMP、A2A、模型通道）SHALL 在请求头携带本轮 `X-Trace-Id`，无入站 trace 的后台任务 SHALL 使用统一占位值 `-`（不得省略）。每个服务启动成功后 SHALL 输出且仅输出一条 `service.started` 启动报告（事件名固定，单行固定字段顺序 `name=<服务名> port=<实际监听端口> profiles=<生效 profile> costMs=<启动耗时>`，配统一 banner），并可经 `agent.startup.report.enabled=false` 关闭（关闭后其余行为不变）。

#### Scenario: 缺失 trace 自动生成

- **WHEN** 请求未携带 `X-Trace-Id`
- **THEN** 入口生成 UUID trace 并回写响应头、注入响应体 `traceId`，同一请求的日志携带同一值

#### Scenario: 透传已有 trace

- **WHEN** 请求携带 `X-Trace-Id: abc123`
- **THEN** 响应头与响应体 `traceId` 均为 `abc123`，日志与出站请求沿用 `abc123`

#### Scenario: 启动报告

- **WHEN** 服务启动成功（且未关闭启动报告）
- **THEN** 日志中出现且仅出现一条 `service.started name=<服务名> port=<实际端口> profiles=<profile> costMs=<非负整数>`

### Requirement: 可观测性端点

系统 SHALL 提供：`GET /actuator/health`（返回 `{"status":"UP"}`；依赖故障时 `status` 非 `UP`）、`GET /health`（返回依赖明细，含 MySQL 探活；数据库不可用时 HTTP 503 + `status=down` + 依赖明细 `db=down`）；`GET /api/v1/admin/health/summary`（`ApiResponse.data` 含 `env`、`modelProvider`、`sessionStore`、`toolCount`、`guardDefaultClass` 五项，camelCase；`modelProvider` 只含 provider 名与 base-url host、不含 API key）；`GET /api/v1/admin/tools`（返回已注册工具清单，元素含 `name`、`permission`、`timeoutSeconds`、`maxResultBytes`、`description`，并给出总数与只读/写操作计数）。

#### Scenario: 健康检查

- **WHEN** 数据库连接不可用
- **THEN** `/health` 返回 503 与 `status=down`，依赖明细含 `db=down`；`/actuator/health` 返回 `status` 非 `UP`

#### Scenario: 摘要不含密钥

- **WHEN** 请求 admin summary
- **THEN** 响应含五个 camelCase 字段，`modelProvider` 不含 API key，`toolCount` 与工具目录条数一致

#### Scenario: 工具清单

- **WHEN** 请求 `GET /api/v1/admin/tools`
- **THEN** 返回已注册工具列表，每项含 `name/permission/timeoutSeconds/maxResultBytes/description`，权限为 `READ_ONLY` 或 `WRITE`

### Requirement: 日志事件与可观测性口径

系统 SHALL 按统一口径记录日志：关键业务节点（需求创建、需求编辑、状态流转、审批与拒绝、评论新增、字典变更、限流拦截、网关路由转发、对话的模型调用与工具调用）各至少一条日志，记录结果（成功/失败）与业务对象标识，同一请求所有日志携带同一 `traceId`，带业务对象的日志同时携带业务标识与操作人。网关 SHALL 对每个转发到上游的请求产生且仅产生一条 `gateway.route` 日志（字段 `route`、`upstream`、`method`、`path`、`status`、`costMs`），级别按响应状态：2xx/3xx `INFO`、4xx `WARN`、5xx `ERROR`；运维接口、静态资源、CORS 预检与非 `/api/**` 路径 MUST NOT 产生该日志。级别口径：关键节点与结论 `INFO`、明细 `DEBUG`（生产默认不输出）、可恢复异常降级 `WARN`、导致请求失败且非用户输入错误 `ERROR`。落盘日志 SHALL 脱敏（规则见 dialogue-runtime），日志为旁路行为不得改变业务结果；异常日志 SHALL 含 `traceId`、请求路径或业务动作、错误码、异常类型与关键上下文，响应体不泄露内部异常类型、SQL 或内网地址。

#### Scenario: 正常转发留一条

- **WHEN** 客户端 `GET /api/rdmp/api/v1/requirements` 被网关转发到上游并返回 200
- **THEN** 日志恰好一条 `gateway.route`，含 `route=rdmp`、`upstream`、`method=GET`、`path`、`status=200` 与非负 `costMs`，与同请求其它日志共用同一 `traceId`

#### Scenario: 预检与运维接口不留路由日志

- **WHEN** 客户端发起 `OPTIONS /api/agent/api/v1/chat` 或请求 `GET /actuator/health`
- **THEN** 日志中不出现 `gateway.route`

#### Scenario: 业务节点留痕

- **WHEN** 对一条处于 `REVIEWING` 的需求执行 `approve`
- **THEN** 日志中出现该次流转记录，含需求编号、动作、流转前后状态与操作人，并可按 `traceId` 或需求编号检索出该次操作完整序列

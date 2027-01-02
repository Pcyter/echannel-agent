# rdmp-dialogue-tool-calling Specification

## Purpose

Lets users invoke the RDMP requirement tool set from the chat box — create, query and approve requirements — with the large model producing structured JSON tool calls that are validated against an explicit allowlist and authorization boundary before any state change. The project tools that shipped with the original six-tool catalog were removed together with the project-management capability.

## Requirements

### Requirement: Tool calls MUST originate from large-model JSON

The system SHALL route every tool call initiated from the chat box through the large model, which MUST return a single JSON object selecting a tool and its arguments. Deterministic keyword slot parsing MUST NOT invoke tools directly. Non-tool conversation MAY still be handled by the general text dialogue runtime.

#### Scenario: Natural-language requirement creation produces a JSON tool call
- **WHEN** a user submits "帮我新建一条需求：项目1，登录失败重试，P1" in the chat box
- **THEN** the model returns `{"tool":"rdmp_requirement_create","arguments":{"projectId":1,"title":"登录失败重试","priority":"P1"}}` and the system executes that tool

#### Scenario: Model declines to call a tool
- **WHEN** the model returns `{"tool":null,"reason":"..."}` for a conversational message with no missing required field
- **THEN** the system performs no tool invocation and returns a friendly natural-language answer (or, when required fields are missing, a user-facing clarification listing those fields)

#### Scenario: Conversational reply keeps the authorization boundary
- **WHEN** the model declines to call a tool while the session has authorized write tools
- **THEN** the system executes nothing, states that no operation was performed, and keeps the tool catalog and write authorization rules unchanged

### Requirement: Default-deny authorization for write tools

The system SHALL allow the `READ_ONLY` tool (`rdmp_requirement_query`) by default and MUST require the session `allowedTools` to explicitly list any `WRITE` tool (`rdmp_requirement_create`, `rdmp_requirement_approve`, `rdmp_requirement_reject`) on the current call. The UI authorization checkboxes MUST default to unchecked and MUST offer exactly these three write tools.

#### Scenario: Write tool invoked without authorization

- **WHEN** the model proposes `rdmp_requirement_reject` while `allowedTools` is empty
- **THEN** the system returns a degraded reply with `ToolNotAllowed / 授权` and makes no upstream call

#### Scenario: User authorizes a write tool in the chat UI

- **WHEN** the user checks the authorization box for a specific WRITE tool and submits a matching request
- **THEN** the request carries that tool name in `allowedTools` and the authorized tool executes

#### Scenario: Reject authorization is independent of approve

- **WHEN** the user authorizes only `rdmp_requirement_approve` and asks to reject a requirement
- **THEN** the reject call is refused as unauthorized while approve remains available

### Requirement: 写授权按调用上下文生效且不被计划模式放大

系统 SHALL 把本轮授权清单、调用身份与执行记录随每次调用上下文传递，使授权判定跟随调用而非绑定在某个智能体实例上；该边界 SHALL 覆盖子 Agent、计划模式、工作区工具与沙箱执行，MUST NOT 被全局跳过权限模式放宽；计划模式的只读阶段与退出确认 SHALL NOT 隐式增加任何写工具授权，任何写入仍须由本轮授权清单显式允许。

#### Scenario: 同一运行时服务多会话并发授权隔离

- **WHEN** 会话 A 已授权 `rdmp_requirement_approve`，会话 B 未授权写工具，两者并发访问同一运行时
- **THEN** 会话 A 的审批可执行，会话 B 的写调用被拒绝，互不影响

#### Scenario: 计划模式退出后仍需显式授权

- **WHEN** 会话在计划模式中完成计划并获确认退出，随后模型请求调用未授权的写工具
- **THEN** 系统按默认拒绝处理，不执行该工具并返回需要授权的可读回复

#### Scenario: Delegated sub-agent cannot widen authorization

- **WHEN** the main agent delegates a task to a sub-agent while `allowedTools` is empty, and the sub-agent proposes `rdmp_requirement_create`
- **THEN** the sub-agent's write call is denied by inherited default-deny rules and no upstream write occurs

### Requirement: Requirement tools behavior

The system SHALL support requirement creation (U05), query (U06), and approval (U07 + U09) with the existing RDMP constraints: `title` required on creation with no project identifier; `reporter`/`operator` taken from `X-User-Id`; created requirements start in `DRAFT`; approval transitions `REVIEWING` to `SCHEDULED` with `version` optimistic lock and reviewer soft constraint.

#### Scenario: Authorized requirement creation

- **WHEN** the model proposes `rdmp_requirement_create` with `title` (and no project field) and the tool is authorized
- **THEN** RDMP creates a DRAFT requirement with `reqCode` and the reply reports the returned id, `reqCode`, and status

#### Scenario: Authorized requirement approval

- **WHEN** the model proposes `rdmp_requirement_approve` with an id for a `REVIEWING` requirement and the tool is authorized
- **THEN** the system fetches the current `version` when omitted and transitions the requirement to `SCHEDULED`

### Requirement: Strict argument binding and honest degradation

The system SHALL bind model JSON arguments to each tool's strongly typed input, rejecting unknown fields and invalid types. Malformed or unparseable model JSON MUST degrade with `ToolCallInvalid / 参数`; upstream RDMP errors MUST surface their error codes in evidence without fabricating success.

#### Scenario: Unknown argument in model JSON
- **WHEN** the model returns an argument key not defined by the target tool's input
- **THEN** the system rejects the call with `ToolCallInvalid / 参数` and performs no tool execution

#### Scenario: Model channel does not produce JSON
- **WHEN** the configured model provider is `mock` and returns plain text
- **THEN** the system degrades with `ToolCallInvalid / 参数` and explicitly states that no tool was executed

### Requirement: Guarded model access and traceable replies

The system SHALL send the tool-planning prompt and user input through the guarded model gateway so that gatekeeper inspection and audit logging apply. Every executed tool call SHALL produce a reply with conclusion, evidence, suggestion, and confidence, with the tool name as evidence source.

#### Scenario: Tool call audit trail
- **WHEN** an authorized tool executes after model planning
- **THEN** the audit log contains a `model.chat` record and the reply evidence names the executed tool and its result summary

#### Scenario: Runtime does not reach the model directly
- **WHEN** the dialogue runtime asks the model for the next step
- **THEN** the request passes through the guarded model gateway (outbound content check, masking, audit) and no runtime-level client bypasses it

#### Scenario: Authorization survives the runtime change
- **WHEN** the runtime decides to call a write tool while the session has not authorized it
- **THEN** no upstream call happens and the reply asks the user to authorize, exactly as before the runtime change

### Requirement: Four-tool RDMP catalog and allowlist

The system SHALL expose the dialogue-callable RDMP tool catalog: `rdmp_requirement_create`, `rdmp_requirement_query`, `rdmp_requirement_approve`, `rdmp_requirement_reject`, plus the read-only precise-lookup tool `rdmp_requirement_query_by_code`. The model MUST only select from this catalog; any other tool name SHALL be rejected. Project tools no longer exist in the catalog. `rdmp_requirement_query_by_code` is `READ_ONLY` and allowed by default; it MUST NOT appear in the write-authorization checklist.

#### Scenario: Model hallucinates a tool name

- **WHEN** the model returns `{"tool":"rdmp_requirement_drop","arguments":{}}`
- **THEN** the system rejects the call with `ToolNotAllowed / 授权` and performs no write

#### Scenario: Catalog matches the authorization list

- **WHEN** the model receives the tool catalog in its system prompt
- **THEN** the catalog lists the requirement tool names with their permission levels and input field names; the write-authorization list offers exactly the three write tools (create, approve, reject); `rdmp_requirement_query_by_code` is listed as read-only and is NOT among the write-authorization checkboxes

#### Scenario: Removed project tool is rejected

- **WHEN** the model returns `{"tool":"rdmp_project_create","arguments":{"projectCode":"PRJ-1","name":"项目1"}}`
- **THEN** the system rejects the call with `ToolNotAllowed / 授权` and performs no upstream call

### Requirement: 按需求编号精准查询工具

受控 MCP 工具面 SHALL 提供只读工具 `rdmp_requirement_query_by_code`，入参为需求编号 `reqCode`（精确匹配），返回该编号对应需求的可观测详情（编号、标题、当前状态与版本号）。该工具 MUST 按 `reqCode` 精确匹配，MUST NOT 退化为标题模糊匹配。工具为 `READ_ONLY`，默认放行；调用仅需携带 `X-User-Id` 与 `X-Trace-Id` 身份，MUST NOT 写入任何数据。该工具不改变写工具的默认拒绝授权口径。

#### Scenario: 按编号命中返回详情

- **WHEN** 调用方以 `rdmp_requirement_query_by_code` 提交一个存在的 `reqCode`（如 `REQ-20261224-0001`）并携带合法身份
- **THEN** 系统返回该需求的编号、标题、当前状态与版本号，且零写入

#### Scenario: 编号未命中返回空而非报错

- **WHEN** 调用方提交的 `reqCode` 在需求平台查不到
- **THEN** 系统返回空结果（0 条）并说明该编号不存在，不抛出未命中错误，且零写入

#### Scenario: 缺少身份默认拒绝

- **WHEN** 调用 `rdmp_requirement_query_by_code` 但未携带 `X-User-Id` 或 `X-Trace-Id`
- **THEN** 系统按默认拒绝口径返回授权失败（`ToolNotAuthorized`），不执行查询，且零写入

### Requirement: 需求编码与数字标识统一解析后再执行

对话工具 SHALL 接受需求编码或数字标识作为目标，并在调用上游前把编码解析为数字标识；解析失败时 MUST NOT 把编码直接当成数字标识提交。解析成功时 SHALL 同时取得该需求的当前状态与版本号，用于后续流转。

#### Scenario: 用编码审批

- **WHEN** 用户给出 `REQ-20261213-0006` 并要求审批
- **THEN** 系统先解析出该需求的数字标识、当前状态与版本号，再发起流转，用户不需要另行提供数字标识

#### Scenario: 编码无法解析

- **WHEN** 用户给出的编码在需求平台查不到
- **THEN** 系统说明编码未命中并列出候选或建议核对，不发起任何流转

#### Scenario: 编码与数字标识不一致

- **WHEN** 用户在同一轮里同时给出编码与数字标识，且两者指向不同需求
- **THEN** 系统不执行流转，先说明冲突并请用户确认以哪一个为准

### Requirement: 审批与驳回按解析、预检、执行三段编排

审批或驳回请求 SHALL 在同一轮意图内完成「解析目标需求 → 预检状态与版本 → 执行流转 → 汇报结果」四步，MUST NOT 在完成预检查询后把查询结果当作本轮最终答复。预检发现状态不满足前提（如需求不在评审中）时，系统 MUST NOT 执行流转，并说明当前状态与可行的下一步。

#### Scenario: 一次对话完成审批

- **WHEN** 用户说「做审批 REQ-20261213-0006，同意执行」且该需求处于评审中
- **THEN** 本轮直接完成解析、预检与流转，回复给出流转前后的状态，而不是只返回一条查询结果

#### Scenario: 状态不满足前提

- **WHEN** 目标需求已处于排期或已关闭状态
- **THEN** 系统不执行流转，说明当前状态与该状态允许的动作，并询问是否改为其他操作

#### Scenario: 版本冲突

- **WHEN** 流转时上游因版本号过期拒绝
- **THEN** 系统重新取回最新状态与版本，说明发生并发修改，并在用户确认后重试，不直接报失败

### Requirement: 驳回需求必须附评审意见

系统 SHALL 支持把处于评审中的需求驳回，驳回 MUST 携带非空的评审意见。意见缺失时 SHALL 先追问意见、MUST NOT 执行流转；意见为空白或仅空白字符时按缺失处理。

#### Scenario: 带意见驳回

- **WHEN** 用户说「REQ-20261213-0006 评审驳回，意见需求不明确」且已授权驳回
- **THEN** 系统执行驳回流转，需求进入已驳回状态，评审意见「需求不明确」写入审批记录

#### Scenario: 缺少意见

- **WHEN** 用户只说「驳回这条需求」而未给意见
- **THEN** 系统追问驳回意见，本轮不执行任何流转，并说明驳回必须写明原因

### Requirement: 查询空结果的诊断口径

查询返回 0 条时，系统 SHALL 区分「没有符合条件的需求」与「指定的编码不存在」两种情况，并给出可执行下一步；MUST NOT 只回复总数为 0。

#### Scenario: 关键词是需求编码且无命中

- **WHEN** 用户以需求编码查询而结果为空
- **THEN** 系统说明该编码在需求平台查不到，并建议核对编码或按标题关键词检索

#### Scenario: 条件过窄导致无命中

- **WHEN** 用户按状态与优先级组合查询而结果为空
- **THEN** 系统说明当前条件下没有需求，并给出放宽条件的建议（如去掉优先级或改查全部状态）

### Requirement: 写操作执行前幂等查重

对话编排层 SHALL 在执行任一写工具（创建、审批、驳回）前做只读查重：同一会话在近期窗口内对同一目标实体的同类写意图，若目标已完成流转或已存在等价记录，MUST 返回既有结果并明确说明「该操作已完成」，MUST NOT 再执行一次写操作。并发携带同一 `X-Task-Id`（或同会话同意图）的重复请求 MUST 借助抢占式互斥（如分布式锁）保证只产生一次写入，其余请求等待后返回既有结果。查重仅使用只读手段（查询接口），MUST NOT 依赖前端禁用或用户自觉。幂等缓存命中 SHALL 仅命中非降级（`degraded=false`）的完成结果，降级结果 MUST NOT 被缓存或作为幂等命中返回。

#### Scenario: 同义请求不重复落库

- **WHEN** 用户创建「登录失败重试」需求成功后，两轮内换措辞再提同一标题的需求
- **THEN** 系统识别为同一目标，返回既有需求的编号与状态并说明已存在，需求总数不变

#### Scenario: 并发同任务号不双写

- **WHEN** 两个携带相同 `X-Task-Id` 的创建请求同时到达且写工具均已授权
- **THEN** 仅产生一次成功写入，需求总数恰好多 1 条；另一请求返回同一需求的既有结果或等待合并的结果

#### Scenario: 降级后重试重跑不回旧降级结果

- **WHEN** 同一 `X-Task-Id` 的首轮以 `degraded=true` 结束，用户随后重试
- **THEN** 系统重新执行本轮而不是返回缓存的降级回复

#### Scenario: 查重只做只读调用

- **WHEN** 写工具执行前的幂等查重发生
- **THEN** 查重通过查询类接口完成，审计中不出现查重阶段产生的写操作


### Requirement: 对话新建需求的审批人默认取当前操作人

对话链路执行新建需求写工具时 SHALL 显式携带审批人：调用方已指定则使用指定值，未指定时 MUST 默认取当前操作人身份，MUST NOT 以空审批人提交，以保证新建后的需求仍可被同一操作人审批流转。

#### Scenario: 未指定审批人时自动填充

- **WHEN** 用户在对话中要求新建需求且未提及审批人，本轮已授权写操作
- **THEN** 创建请求携带当前操作人作为审批人，需求创建成功且后续可由该操作人审批

#### Scenario: 显式指定审批人

- **WHEN** 用户明确指定审批人为他人并要求新建需求
- **THEN** 创建请求携带该指定审批人，不覆盖为当前操作人

### Requirement: 需求平台认证与授权失败的对话诊断

对话工具收到 RDMP 的认证或授权错误时，系统 SHALL 按错误码给出独立的、可执行的用户可见提示，MUST NOT 将其表述为“需求不存在”“暂时查不到需求”或普通的“需求平台暂时不可用”。`1013` 表示 Agent 到需求平台的服务认证未通过；`1015` 表示服务账号或相关身份仍需完成强制改密；`1016` 表示已认证身份无权限。提示 SHALL 保留追踪号，并区分“浏览器登录已失效”和“Agent 服务凭证未配置/不一致”两类不同修复路径。

#### Scenario: 内部服务凭证缺失或不一致

- **WHEN** 需求查询或写工具收到 RDMP `code=1013`，且该调用来自 Agent 服务端工具链
- **THEN** 对话说明“Agent 服务尚未获得需求平台访问授权（服务凭证缺失或不一致）”，提示联系管理员检查 RDMP、Runtime、Graph 的内部凭证配置，并展示追踪号；不得声称需求编码不存在，也不得提示用户仅重新登录网页即可修复服务间配置

#### Scenario: 网页登录态失效不被误报为需求不存在

- **WHEN** 浏览器直连 RDMP 的请求收到 HTTP 401 或 `code=1013`
- **THEN** 前端清理失效会话并返回登录页；对话工具链若收到同类错误，按服务认证失败提示处理，不把空结果或 401 解释为“暂时查不到需求”

#### Scenario: 强制改密拦截

- **WHEN** 工具调用收到 RDMP `code=1015`
- **THEN** 对话说明需求平台身份仍需完成初始密码修改，本次未执行写入，并给出管理员处理或完成改密的下一步；不得提示需求不存在

#### Scenario: 已认证但无权限

- **WHEN** 工具调用收到 RDMP `code=1016`
- **THEN** 对话说明当前服务身份或操作人无权执行该需求操作，本次未执行写入，并建议联系管理员调整角色或审批人配置

#### Scenario: 认证失败不被缓存为查询空结果

- **WHEN** 需求查询因 `1013`、`1015` 或 `1016` 失败
- **THEN** 系统不缓存“0 条需求”或“编码不存在”结论，后续在凭证修复后重试会重新调用 RDMP

### Requirement: 对话身份与网页登录用户保持一致

网页控制台发起的对话请求 SHALL 携带当前登录用户的稳定身份标识，Runtime 调用 RDMP 写工具时 MUST 透传该标识作为操作人；未取得网页登录身份的通道（如服务间 A2A 或匿名本地调试）SHALL 使用显式的受控服务身份或 `anonymous`，不得伪装成某个网页用户。

#### Scenario: 已登录网页用户发起创建

- **GIVEN** 网页当前登录用户为 `alice`
- **WHEN** `alice` 在对话中授权创建需求
- **THEN** 对话请求与 RDMP 写调用均能关联到 `alice`，需求提出人记录为 `alice`

#### Scenario: 对话请求缺少网页用户标识

- **WHEN** 对话入口未提供终端用户标识
- **THEN** 系统使用受控默认身份执行允许的只读操作；若 RDMP 因内部凭证缺失拒绝，则返回服务认证诊断，不得伪造 `web-console` 为真实操作人


### Requirement: 技能管理工具纳入受控工具面与默认拒绝

系统 SHALL 在对话可调用的受控工具面中提供技能管理工具：只读动作（列出本人技能、查看详情，含查看全局技能的生效与来源）默认允许；写动作（新建/覆盖、编辑正文或附属文件、启用、停用、删除、fork 为个人技能）MUST 要求本轮请求显式授予技能管理权限（`allowedTools` 含 `user_skill_manage`）才可执行，否则拒绝并返回中文「需要授权」说明，且不执行任何写入。技能管理工具 SHALL 与业务工具相同地接受调用上下文中的用户身份、授权清单与记录器，并按用户隔离其可见与可写的技能范围。**对话内的技能写操作 MUST 只作用于当前用户的个人技能目录与 fork 目标；对话工具 MUST NOT 写全局技能目录，全局技能的维护仅能经管理员维护接口完成。**该工具 MUST NOT 改变既有 RDMP 工具的授权与行为；前端授权勾选 MUST 新增并默认不勾选 `user_skill_manage`，且 MUST NOT 出现任何「全选」或隐式授予该权限的快捷方式。

#### Scenario: 未授权时模型发起技能写入

- **WHEN** 用户要求「把刚才生成的技能直接保存」，但本轮未授予 `user_skill_manage`
- **THEN** 技能写入工具调用被拒绝，系统返回需要授权的中文说明，正式技能目录与草稿均无新增

#### Scenario: 授权后完成安装

- **WHEN** 用户勾选技能管理授权并确认保存模型生成的技能
- **THEN** 系统执行写入，返回安装成功回执，审计记录中包含该工具名、用户标识与 traceId

#### Scenario: 子 Agent 尝试技能写入

- **WHEN** 子 Agent 被委派任务并尝试调用技能写入动作
- **THEN** 拒绝规则继承自父会话，按本轮授权清单判定，不因委派而放宽

#### Scenario: 只读查询无需授权

- **WHEN** 用户询问「我有哪些技能」或在对话中查看本人技能详情
- **THEN** 列表与详情返回当前用户技能的名称、描述与启用状态，不包含其他用户内容，且不要求任何写授权

#### Scenario: 跨用户详情访问被拒绝

- **WHEN** 请求携带用户 A 的身份访问或修改属于用户 B 的技能
- **THEN** 系统返回不存在或拒绝，且不泄露 B 的技能正文与资源

#### Scenario: 对话内 fork 全局技能只写个人目录

- **WHEN** 用户在对话中要求「基于全局技能 `sql-lint` 做一份我自己的」并授权 `user_skill_manage`
- **THEN** 系统把全局 `sql-lint` 完整复制到该用户的个人技能目录（fork），全局目录零变化，用户获得可继续编辑的个人副本

#### Scenario: 对话内不得写全局技能目录

- **WHEN** 用户（即便授权 `user_skill_manage`）在对话中要求「直接改全局 `sql-lint`」
- **THEN** 对话工具拒绝指向全局目录的写入，提示走管理员维护接口或 fork 个人副本，全局内容零变化

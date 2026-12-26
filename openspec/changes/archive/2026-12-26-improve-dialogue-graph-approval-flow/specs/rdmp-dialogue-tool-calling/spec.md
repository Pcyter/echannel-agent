# Spec Delta

## REMOVED Requirements

### Requirement: Three-tool RDMP catalog and allowlist

**Reason**: 对话工具目录新增驳回工具，三件套口径不再成立。

**Migration**: 由本变更新增的 `Four-tool RDMP catalog and allowlist` 取代；模型提示词中的工具目录、前端写操作授权清单与默认拒绝规则按四件套（创建、查询、审批、驳回）配置，原有三件套名称与调用方式保持不变。

## MODIFIED Requirements

### Requirement: Default-deny authorization for write tools

The system SHALL allow the `READ_ONLY` tool (`rdmp_requirement_query`) by default and MUST require the session `allowedTools` to explicitly list any `WRITE` tool (`rdmp_requirement_create`, `rdmp_requirement_approve`, `rdmp_requirement_reject`). The UI authorization checkboxes MUST default to unchecked and MUST offer exactly these three write tools.

#### Scenario: Write tool invoked without authorization

- **WHEN** the model proposes `rdmp_requirement_reject` while `allowedTools` is empty
- **THEN** the system returns a degraded reply with `ToolNotAllowed / 授权` and makes no upstream call

#### Scenario: User authorizes a write tool in the chat UI

- **WHEN** the user checks the authorization box for a specific WRITE tool and submits a matching request
- **THEN** the request carries that tool name in `allowedTools` and the authorized tool executes

#### Scenario: Reject authorization is independent of approve

- **WHEN** the user authorizes only `rdmp_requirement_approve` and asks to reject a requirement
- **THEN** the reject call is refused as unauthorized while approve remains available

## ADDED Requirements

### Requirement: Four-tool RDMP catalog and allowlist

The system SHALL expose exactly four dialogue-callable RDMP tools: `rdmp_requirement_create`, `rdmp_requirement_query`, `rdmp_requirement_approve`, `rdmp_requirement_reject`. The model MUST only select from this catalog; any other tool name SHALL be rejected. Project tools no longer exist in the catalog.

#### Scenario: Model hallucinates a tool name

- **WHEN** the model returns `{"tool":"rdmp_requirement_drop","arguments":{}}`
- **THEN** the system rejects the call with `ToolNotAllowed / 授权` and performs no write

#### Scenario: Catalog matches the authorization list

- **WHEN** the model receives the tool catalog in its system prompt
- **THEN** the catalog lists exactly the four requirement tool names with their permission levels and input field names, and the write-authorization list offers exactly the three write tools (create, approve, reject)

#### Scenario: Removed project tool is rejected

- **WHEN** the model returns `{"tool":"rdmp_project_create","arguments":{"projectCode":"PRJ-1","name":"项目1"}}`
- **THEN** the system rejects the call with `ToolNotAllowed / 授权` and performs no upstream call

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

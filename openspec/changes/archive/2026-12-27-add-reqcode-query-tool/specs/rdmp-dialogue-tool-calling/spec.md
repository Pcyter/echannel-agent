# Spec Delta

## MODIFIED Requirements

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

## ADDED Requirements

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

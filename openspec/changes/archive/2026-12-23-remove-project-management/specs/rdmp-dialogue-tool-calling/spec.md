# Spec Delta

## Purpose

把已固化的对话工具调用契约从「需求 + 项目六工具」收敛为「需求三工具」，与项目管理能力下线后的实现保持一致。

## MODIFIED Requirements

### Requirement: Six-tool RDMP catalog and allowlist

The system SHALL expose exactly three dialogue-callable RDMP tools: `rdmp_requirement_create`, `rdmp_requirement_query`, `rdmp_requirement_approve`. The model MUST only select from this catalog; any other tool name SHALL be rejected. Project tools (`rdmp_project_create`, `rdmp_project_query`, `rdmp_project_archive`) no longer exist in the catalog.

#### Scenario: Model hallucinates a tool name

- **WHEN** the model returns `{"tool":"rdmp_requirement_drop","arguments":{}}`
- **THEN** the system rejects the call with `ToolNotAllowed / 授权` and performs no write

#### Scenario: Project tools are available in the catalog

- **WHEN** the model receives the tool catalog in its system prompt
- **THEN** the catalog lists exactly the three requirement tool names with their permission levels and input field names, and contains no project tool (项目工具已随能力下线移除)

#### Scenario: Removed project tool is rejected

- **WHEN** the model returns `{"tool":"rdmp_project_create","arguments":{"projectCode":"PRJ-1","name":"项目1"}}`
- **THEN** the system rejects the call with `ToolNotAllowed / 授权` and performs no upstream call

### Requirement: Default-deny authorization for write tools

The system SHALL allow the `READ_ONLY` tool (`rdmp_requirement_query`) by default and MUST require the session `allowedTools` to explicitly list any `WRITE` tool (`rdmp_requirement_create`, `rdmp_requirement_approve`). The UI authorization checkboxes MUST default to unchecked and MUST offer exactly these two write tools.

#### Scenario: Write tool invoked without authorization

- **WHEN** the model proposes `rdmp_requirement_create` while `allowedTools` is empty
- **THEN** the system returns a degraded reply with `ToolNotAllowed / 授权` and makes no upstream call

#### Scenario: User authorizes a write tool in the chat UI

- **WHEN** the user checks the authorization box for a specific WRITE tool and submits a matching request
- **THEN** the request carries that tool name in `allowedTools` and the authorized tool executes

### Requirement: Requirement tools behavior

The system SHALL support requirement creation (U05), query (U06), and approval (U07 + U09) with the existing RDMP constraints: `title` required on creation with no project identifier; `reporter`/`operator` taken from `X-User-Id`; created requirements start in `DRAFT`; approval transitions `REVIEWING` to `SCHEDULED` with `version` optimistic lock and reviewer soft constraint.

#### Scenario: Authorized requirement creation

- **WHEN** the model proposes `rdmp_requirement_create` with `title` (and no project field) and the tool is authorized
- **THEN** RDMP creates a DRAFT requirement with `reqCode` and the reply reports the returned id, `reqCode`, and status

#### Scenario: Authorized requirement approval

- **WHEN** the model proposes `rdmp_requirement_approve` with an id for a `REVIEWING` requirement and the tool is authorized
- **THEN** the system fetches the current `version` when omitted and transitions the requirement to `SCHEDULED`

## REMOVED Requirements

### Requirement: Project tools behavior

**Reason**: 项目管理能力整体下线，三个项目工具已从代码与工具目录中删除，`/api/v1/projects` 全部路径返回 HTTP 404 + `code=1001`。

**Migration**: 需要项目维度的历史调用改用需求三工具；项目数据结构 `t_req_project` 仅作历史留存，无读写路径。

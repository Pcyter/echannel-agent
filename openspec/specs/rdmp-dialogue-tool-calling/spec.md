# rdmp-dialogue-tool-calling Specification

## Purpose

Lets users invoke the full RDMP requirement and project tool set from the chat box, with the large model producing structured JSON tool calls that are validated against an explicit allowlist and authorization boundary before any state change.

## Requirements

### Requirement: Tool calls MUST originate from large-model JSON

The system SHALL route every tool call initiated from the chat box through the large model, which MUST return a single JSON object selecting a tool and its arguments. Deterministic keyword slot parsing MUST NOT invoke tools directly. Non-tool conversation MAY still be handled by the general text dialogue runtime.

#### Scenario: Natural-language requirement creation produces a JSON tool call
- **WHEN** a user submits "帮我新建一条需求：项目1，登录失败重试，P1" in the chat box
- **THEN** the model returns `{"tool":"rdmp_requirement_create","arguments":{"projectId":1,"title":"登录失败重试","priority":"P1"}}` and the system executes that tool

#### Scenario: Model declines to call a tool
- **WHEN** the model returns `{"tool":null,"reason":"..."}` for a conversational message
- **THEN** the system performs no tool invocation and returns a low-confidence clarification reply containing the reason

### Requirement: Six-tool RDMP catalog and allowlist

The system SHALL expose exactly six dialogue-callable RDMP tools: `rdmp_requirement_create`, `rdmp_requirement_query`, `rdmp_requirement_approve`, `rdmp_project_create`, `rdmp_project_query`, `rdmp_project_archive`. The model MUST only select from this catalog; any other tool name SHALL be rejected.

#### Scenario: Model hallucinates a tool name
- **WHEN** the model returns `{"tool":"rdmp_requirement_drop","arguments":{}}`
- **THEN** the system rejects the call with `ToolNotAllowed / 授权` and performs no write

#### Scenario: Project tools are available in the catalog
- **WHEN** the model receives the tool catalog in its system prompt
- **THEN** the catalog includes all six RDMP tool names, their permission levels, and their input field names

### Requirement: Default-deny authorization for write tools

The system SHALL allow `READ_ONLY` tools (`rdmp_requirement_query`, `rdmp_project_query`) by default and MUST require the session `allowedTools` to explicitly list any `WRITE` tool (`rdmp_requirement_create`, `rdmp_requirement_approve`, `rdmp_project_create`, `rdmp_project_archive`). The UI authorization checkboxes MUST default to unchecked.

#### Scenario: Write tool invoked without authorization
- **WHEN** the model proposes `rdmp_requirement_create` or `rdmp_project_create` while `allowedTools` is empty
- **THEN** the system returns a degraded reply with `ToolNotAllowed / 授权` and makes no upstream call

#### Scenario: User authorizes a write tool in the chat UI
- **WHEN** the user checks the authorization box for a specific WRITE tool and submits a matching request
- **THEN** the request carries that tool name in `allowedTools` and the authorized tool executes

### Requirement: Requirement tools behavior

The system SHALL support requirement creation (U05), query (U06), and approval (U07 + U09) with the existing RDMP constraints: `projectId` and `title` required on creation; `reporter`/`operator` taken from `X-User-Id`; created requirements start in `DRAFT`; approval transitions `REVIEWING` to `SCHEDULED` with `version` optimistic lock and reviewer soft constraint.

#### Scenario: Authorized requirement creation
- **WHEN** the model proposes `rdmp_requirement_create` with `projectId` and `title` and the tool is authorized
- **THEN** RDMP creates a DRAFT requirement with `reqCode` and the reply reports the returned id, `reqCode`, and status

#### Scenario: Authorized requirement approval
- **WHEN** the model proposes `rdmp_requirement_approve` with an id for a `REVIEWING` requirement and the tool is authorized
- **THEN** the system fetches the current `version` when omitted and transitions the requirement to `SCHEDULED`

### Requirement: Project tools behavior

The system SHALL support project creation (U01), query (U02/U03), and archive (U04). `rdmp_project_create` MUST require `projectCode` matching `^[A-Z0-9_-]{1,32}$` and `name`, and surface the duplicate-code error (1004). `rdmp_project_archive` MUST freeze an existing project (`status=0`) idempotently. No project approval state machine is introduced.

#### Scenario: Authorized project creation
- **WHEN** the model proposes `rdmp_project_create` with a unique `projectCode` and `name` and the tool is authorized
- **THEN** RDMP creates an active project and the reply reports the returned id, `projectCode`, and `name`

#### Scenario: Authorized project archive
- **WHEN** the model proposes `rdmp_project_archive` with an existing project id and the tool is authorized
- **THEN** the project status becomes `0` and repeated archive requests remain successful

#### Scenario: Duplicate project code
- **WHEN** `rdmp_project_create` is called with an existing `projectCode`
- **THEN** the system returns a degraded reply whose evidence contains `RDMP code=1004` and performs no creation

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

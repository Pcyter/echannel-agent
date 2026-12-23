# Spec Delta

## MODIFIED Requirements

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

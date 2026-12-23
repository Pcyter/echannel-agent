# Spec Delta

## MODIFIED Requirements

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

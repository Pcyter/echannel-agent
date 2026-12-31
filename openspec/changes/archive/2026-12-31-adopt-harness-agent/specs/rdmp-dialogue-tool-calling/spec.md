# Spec Delta

## MODIFIED Requirements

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

## ADDED Requirements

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

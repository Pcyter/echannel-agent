# Spec Delta

## ADDED Requirements

### Requirement: 出站调用须携带链路标识

本服务向其它服务或模型通道发起调用时 SHALL 在请求头携带本轮 `traceId`，其值 MUST 与入站请求、响应头及本地日志中的 `traceId` 相同，MUST NOT 另造第二套链路标识。调用方在没有 `traceId` 的场景（如后台任务）SHALL 使用统一的占位值，MUST NOT 省略该头。

#### Scenario: 模型通道出站带同一 traceId

- **WHEN** 一次对话经网关进来并触发模型调用
- **THEN** 模型侧收到的 `X-Trace-Id` 与网关回写响应头的值一致，模型侧日志凭该值即可与本轮日志串起来

#### Scenario: 无入站标识时用占位值

- **WHEN** 调用由没有 `traceId` 的后台任务发起
- **THEN** 出站请求仍带 `X-Trace-Id`，值为统一占位（如 `-`），不出现该头缺失

#### Scenario: 已有链路不受影响

- **WHEN** 服务间 A2A 调用或需求管理接口调用已按现有口径带 `X-Trace-Id`
- **THEN** 行为保持不变，不出现第二个链路头或改名的头

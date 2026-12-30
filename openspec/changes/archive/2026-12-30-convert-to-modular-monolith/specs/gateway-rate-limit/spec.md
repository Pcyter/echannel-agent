# Spec Delta

## ADDED Requirements

### Requirement: 单体入口执行等效限流

单体形态下，凡经单体入口进入、路径以 `/api/agent/`、`/api/graph/`、`/api/runtime/` 开头的请求 SHALL 受同一个全进程共享的令牌桶约束；`/api/rdmp/**` 与 `/actuator/health` 等运维接口 MUST NOT 受限流影响；超限请求 MUST 不进入业务能力，直接返回 429 结构化响应。

#### Scenario: 单体三前缀共用令牌桶

- **WHEN** 单体进程内 `/api/agent/**` 请求已耗尽桶内令牌，紧接着请求 `/api/graph/**` 与 `/api/runtime/**`
- **THEN** 两者均返回 429 且不进入对应业务能力，此后 `/api/rdmp/**` 仍正常返回

#### Scenario: 单体超限响应结构一致

- **WHEN** 单体入口因令牌桶为空拒绝请求
- **THEN** 响应状态码为 429，响应体为 JSON，含非零 `code`、含「请求过于频繁」语义的中文 `message` 以及与响应头一致的 `traceId`，并产生 `gateway.rate-limit.rejected` 日志

#### Scenario: 阈值配置生效

- **WHEN** 调整单体配置中的令牌桶容量或补充速率并重启单进程
- **THEN** 同样的请求序列按新阈值拒绝或放行，且 `gateway.rate-limit.capacity`、`gateway.rate-limit.refill-per-second`、`gateway.rate-limit.log-max-per-second` 仍可配置

#### Scenario: 运维接口不受限流影响

- **WHEN** 单体的 Agent 类前缀已触发限流拒绝，此时请求 `GET /actuator/health`
- **THEN** 健康检查正常返回，不受令牌桶影响

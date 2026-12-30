# gateway-rate-limit Specification

## Purpose

网关对经其转发的 Agent 对话类请求提供全局 QPS 限流保护，防止并发请求打挂 LLM 上游，同时不影响其余路由与网关自有接口。

## Requirements

### Requirement: Agent 路由请求受全局 QPS 限流

凡经网关进入、目标为对话类运行时前缀（`/api/agent/**`、`/api/graph/**`、`/api/runtime/**`）的请求，SHALL 受一个全实例共享的令牌桶约束：桶容量与补充速率由配置指定，默认 10 个突发容量、每秒补充 5 个令牌。取到令牌的请求 SHALL 正常转发至上游。

#### Scenario: 阈值内的请求正常转发

- **WHEN** 并发请求数未超过桶容量
- **THEN** 所有请求均被转发到对应上游并返回上游响应

#### Scenario: 超过阈值的请求被拒绝

- **WHEN** 短时间内到达的三前缀请求数超过令牌桶容量且令牌未及补充
- **THEN** 未取到令牌的请求不转发至上游，直接被网关拒绝

#### Scenario: 令牌随时间恢复

- **WHEN** 一批请求触发拒绝后，等待时长足以让令牌按配置速率补充
- **THEN** 后续请求重新取到令牌并被正常转发

### Requirement: 限流仅作用于 Agent 路由

限流 SHALL 只约束三个对话类运行时路由前缀——`/api/agent/**`、`/api/graph/**`、`/api/runtime/**`；`/api/rdmp/**` 与其它路径 SHALL 不受令牌桶影响。三个前缀共用同一个令牌桶，SHALL NOT 按前缀分别计数。

#### Scenario: RDMP 请求不受限流影响

- **WHEN** Agent 请求已触发限流拒绝，此时发起 `/api/rdmp/**` 请求
- **THEN** RDMP 请求不被限流逻辑拦截，正常转发并返回上游响应

#### Scenario: 网关自身运维接口不受限流影响

- **WHEN** Agent 请求已触发限流拒绝，此时请求网关 `/actuator/health`
- **THEN** 运维接口正常返回，不受令牌桶影响

#### Scenario: Graph 与 Runtime 与 Agent 同桶

- **WHEN** `/api/agent/**` 已耗尽桶内令牌，紧接着请求 `/api/graph/**` 与 `/api/runtime/**`
- **THEN** 两者都被拒绝（同一令牌桶），返回 429；此后 `/api/rdmp/**` 仍正常转发

### Requirement: 超限返回结构化 429 响应

被限流拒绝的请求 SHALL 收到 HTTP 429 与 JSON 响应体，响应体 SHALL 包含与业务响应一致结构的 `code`、用户可读的中文 `message`（明确提示请求过于频繁、请稍后再试）以及本次请求的 `traceId`。

#### Scenario: 超限响应内容

- **WHEN** 请求因限流被拒绝
- **THEN** 响应状态码为 429，响应体为 JSON，包含非零 `code`、含"请求过于频繁"语义的中文 `message`，以及与请求/响应头一致的 `traceId`

### Requirement: 限流阈值可配置

限流阈值（令牌补充速率与桶容量）SHALL 通过网关配置文件指定，修改配置并重启后按新阈值生效。

#### Scenario: 调整阈值改变拒绝行为

- **WHEN** 将令牌补充速率与桶容量调小并重启网关
- **THEN** 同样的请求序列中，更多请求被 429 拒绝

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

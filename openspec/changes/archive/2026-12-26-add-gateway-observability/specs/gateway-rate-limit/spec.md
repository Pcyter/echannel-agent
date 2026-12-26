# Spec Delta

## MODIFIED Requirements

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

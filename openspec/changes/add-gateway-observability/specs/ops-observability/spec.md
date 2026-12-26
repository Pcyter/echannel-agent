# Spec Delta

## ADDED Requirements

### Requirement: 网关路由转发逐请求留痕

网关 SHALL 对每个转发到上游的请求产生且仅产生一条路由日志，事件名 `gateway.route`，含路由 id、上游目标、HTTP 方法、请求路径、响应状态码与耗时 `costMs`。级别按响应状态：2xx/3xx 用 `INFO`，4xx 用 `WARN`，5xx 用 `ERROR`。运维接口、静态资源、CORS 预检与非 `/api/**` 路径 MUST NOT 产生该日志。

#### Scenario: 正常转发留一条

- **WHEN** 客户端 `GET /api/rdmp/api/v1/requirements` 被转发到 rdmp 上游并返回 200
- **THEN** 日志中恰好一条 `gateway.route`，含 `route=rdmp`、`upstream=http://localhost:8084`、`method=GET`、`path=/api/rdmp/api/v1/requirements`、`status=200` 与非负 `costMs`，且与同请求其它日志共用同一 `traceId`

#### Scenario: 上游失败按状态升级级别

- **WHEN** 上游对一次 `/api/graph/**` 请求返回 500，或对另一次请求返回 400
- **THEN** 前者路由日志级别为 `ERROR`，后者为 `WARN`，两条的 `status` 与上游实际响应一致

#### Scenario: 预检与运维接口不留路由日志

- **WHEN** 客户端发起 `OPTIONS /api/agent/api/v1/chat` 预检，或请求 `GET /actuator/health`
- **THEN** 日志中不出现 `gateway.route`，且两类请求的响应与启用该日志前一致

### Requirement: 路由未命中须留痕

`/api/**` 请求未匹配任何已配置路由、因此返回 404 时，网关 SHALL 产生一条 `WARN` 记录，事件名 `gateway.route.miss`，含请求方法与路径。该请求的状态码与响应体 MUST 与未启用该日志时一致。

#### Scenario: 未配置前缀不再静默

- **WHEN** 客户端请求 `GET /api/unknown/api/v1/x`，yml 中无任何路由匹配该路径
- **THEN** 响应仍为 404，且日志中出现一条 `gateway.route.miss path=/api/unknown/api/v1/x method=GET`，同一请求不产生 `gateway.route`

### Requirement: 限流拒绝逐次留痕

因限流被拒的请求 SHALL 各产生一条 `WARN` 记录，事件名 `gateway.rate-limit.rejected`，含限流规则名、限流键（请求所属路由前缀）、来源客户端 IP、请求路径、响应状态码与业务码。被拒请求 MUST NOT 产生 `gateway.route`，其 `traceId` MUST 与 429 响应体中的 `traceId` 一致。

#### Scenario: 一次拒绝一条记录

- **WHEN** `/api/runtime/**` 请求因桶空被拒，返回 429（`code=4290`）
- **THEN** 日志中出现一条 `WARN gateway.rate-limit.rejected`，含 `key=/api/runtime`、`path`、`status=429`、`code=4290`、客户端 IP，且 `traceId` 与响应体一致

#### Scenario: 被拒请求不产生转发日志

- **WHEN** 某请求被限流拒绝
- **THEN** 该请求的 `traceId` 下检索不到 `gateway.route`，也不会出现上游服务的访问记录

### Requirement: 限流拒绝日志须有每秒闸门

同一自然秒内的 `gateway.rate-limit.rejected` 记录数 SHALL 不超过配置上限 `gateway.rate-limit.log.max-per-second`（缺省 20，`0` 表示不限制）；超出上限的拒绝 MUST 仅计数，并在该秒结束后补一条 `gateway.rate-limit.rejected.summary`，含该秒被抑制的条数与累计拒绝数。

#### Scenario: 超限部分合并为汇总行

- **WHEN** 某秒内有 50 次拒绝且上限为 20
- **THEN** 该秒内 `gateway.rate-limit.rejected` 恰好 20 条，另有 1 条 `gateway.rate-limit.rejected.summary` 含 `suppressed=30`

#### Scenario: 上限为 0 时逐条落

- **WHEN** 上限配置为 0，某秒内有 50 次拒绝
- **THEN** 该秒内出现 50 条 `gateway.rate-limit.rejected`，不产生汇总行

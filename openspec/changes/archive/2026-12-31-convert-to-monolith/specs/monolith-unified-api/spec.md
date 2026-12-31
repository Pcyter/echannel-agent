# Spec Delta

## Purpose

定义单体应用对外提供的统一 HTTP 路由、响应信封与异常处理、对话类入口限流、链路标识透传及前端代理契约，使外部调用方只需面对一套无网关前缀的 API。

## ADDED Requirements

### Requirement: 统一路由命名空间

系统 SHALL 在唯一 `/api/v1/**` 命名空间提供全部业务接口：对话与会话（`/api/v1/chat`、`/api/v1/chat/stream`、`/api/v1/conversations/**`、`/api/v1/admin/**`）、需求平台（`/api/v1/requirements/**`、`/api/v1/dicts/**`）、需求审批工作流（`/api/v1/workflows/requirements/**`、`/api/v1/workflows/debug/**`）以及 AG-UI 事件流（`/api/v1/agui`）。系统 MUST NOT 再提供 `/api/agent/**`、`/api/rdmp/**`、`/api/graph/**`、`/api/runtime/**` 网关前缀，旧前缀路径 SHALL 返回 HTTP 404。

#### Scenario: 四类业务接口经统一前缀可达

- **WHEN** 客户端分别请求 `POST /api/v1/chat`、`GET /api/v1/requirements`、`POST /api/v1/workflows/requirements` 与 `POST /api/v1/agui`
- **THEN** 四类请求均由同一端口处理并返回对应业务响应，不经过任何网关转发或前缀剥离

#### Scenario: 旧网关前缀已下线

- **WHEN** 客户端请求 `GET /api/rdmp/api/v1/requirements` 或 `GET /api/graph/api/v1/workflows/debug/diagram`
- **THEN** 返回 HTTP 404 与统一响应信封，不转发到任何上游

### Requirement: 统一异常出口与响应信封

系统 SHALL 只有一个全局异常处理入口，所有业务响应 SHALL 使用 `{code, message, data, traceId}` 信封。对话与工作流域的参数错误/资源不存在 SHALL 分别返回 `400`/`404` 与中文可读文案；需求平台域 SHALL 保留既有业务码（`1006` 参数校验失败、`1001` 资源不存在、其余业务码按既有码表）；未预期异常 MUST NOT 向响应暴露异常类型、SQL 或内网地址。

#### Scenario: 需求域校验失败保留业务码

- **WHEN** 客户端向 `POST /api/v1/requirements` 提交缺少必填字段的请求
- **THEN** 返回 HTTP 400、`code=1006`、中文提示与非空 `traceId`

#### Scenario: 对话域未匹配接口返回 404

- **WHEN** 客户端请求 `POST /api/v1/tasks/run`（已下线入口）
- **THEN** 返回 HTTP 404、`code=404` 与中文提示，不出现 500 或 HTML 页面

#### Scenario: 单一异常处理器无歧义

- **WHEN** 同一请求分别触发参数校验失败、业务异常与未预期异常
- **THEN** 三类异常均由唯一处理器映射为统一信封，应用启动不出现 `@ExceptionHandler` 歧义冲突

### Requirement: 对话类入口统一限流

系统 SHALL 对对话与工作流类入口（`/api/v1/chat`、`/api/v1/chat/stream`、`/api/v1/agui`、`/api/v1/workflows/**`）施加全实例共享的令牌桶限流：默认桶容量 10、每秒补充 5 个令牌，阈值 SHALL 可通过 `agent.rate-limit.capacity` 与 `agent.rate-limit.refill-per-second` 配置。`POST /api/v1/requirements/**`、`/api/v1/dicts/**`、`/api/v1/conversations/**`、`/actuator/**` 与其它只读路径 MUST NOT 受该桶约束。

#### Scenario: 阈值内请求正常处理

- **WHEN** 并发对话请求数未超过桶容量与补充速率
- **THEN** 全部请求进入业务处理并返回正常响应

#### Scenario: 超过阈值返回结构化 429

- **WHEN** 短时对话请求耗尽令牌
- **THEN** 未取到令牌的请求返回 HTTP 429、`code=4290`、含「请求过于频繁，请稍后再试」语义的中文 `message` 与本次请求的 `traceId`，且不执行模型调用或业务写入

#### Scenario: 需求平台与运维接口不受限流影响

- **WHEN** 对话请求已触发 429，随后请求 `GET /api/v1/requirements` 与 `GET /actuator/health`
- **THEN** 两类请求均正常返回，不受令牌桶影响

#### Scenario: 调整阈值改变拒绝行为

- **WHEN** 调小 `agent.rate-limit.capacity` 与 `agent.rate-limit.refill-per-second` 并重启
- **THEN** 相同请求序列中更多请求被 429 拒绝

### Requirement: 限流拒绝可审计

系统 SHALL 对每次限流拒绝输出一条 `WARN` 记录，事件名 `monolith.rate-limit.rejected`，含规则名、限流键、客户端 IP、请求路径、状态码与业务码，其 `traceId` MUST 与 429 响应一致；同一自然秒内的该类记录数 SHALL 不超过 `agent.rate-limit.log-max-per-second`（缺省 20，`0` 表示不限制），超出部分 MUST 仅计数并在该秒结束后补一条 `monolith.rate-limit.rejected.summary`（含被抑制条数与累计拒绝数）。

#### Scenario: 一次拒绝一条记录

- **WHEN** 一次 `POST /api/v1/chat` 因桶空返回 429
- **THEN** 日志出现一条 `WARN monolith.rate-limit.rejected`，含 `status=429`、`code=4290`、客户端 IP 与路径，且 `traceId` 与响应体一致

#### Scenario: 超限拒绝合并汇总

- **WHEN** 某秒内有 50 次拒绝且上限为 20
- **THEN** 该秒内明细日志恰好 20 条，另有 1 条 `monolith.rate-limit.rejected.summary` 含 `suppressed=30`

### Requirement: 链路标识贯通

系统 SHALL 为入站请求生成或透传唯一 `traceId`，写入 MDC、响应头与统一信封，并保证进入模型通道等出站调用时以 `X-Trace-Id` 携带同一值；无入站标识的后台任务 SHALL 使用统一占位值，MUST NOT 省略该头或另造第二套链路标识。

#### Scenario: 入站与模型出站同 traceId

- **WHEN** 一次对话请求触发模型调用
- **THEN** 模型侧收到的 `X-Trace-Id` 与响应头、响应信封及本地日志中的 `traceId` 完全一致

### Requirement: 前端代理与 API 基址一致

Vue 控制台 SHALL 保持独立构建，Vite 代理 `/api` SHALL 直连单体应用端口且不再做网关前缀剥离；前端各 API 模块的基址 SHALL 使用统一 `/api/v1/**` 路径，MUST NOT 残留 `/api/agent`、`/api/rdmp`、`/api/graph`、`/api/runtime` 前缀。

#### Scenario: 控制台请求直达单体

- **WHEN** 启动前端 dev server 并打开控制台执行一次对话、一次需求查询与一次 AG-UI 流式问答
- **THEN** 三类请求分别命中 `/api/v1/chat`（或 `/api/v1/agui`）与 `/api/v1/requirements`，均由单体端口直接响应，无 404 或 CORS 失败

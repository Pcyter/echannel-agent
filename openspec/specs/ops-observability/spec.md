# ops-observability Specification

## Purpose

定义系统运行期业务日志的行为契约：关键业务节点必须留下可用日志，字段足以串起一次业务全链，级别与脱敏有统一口径，且日志行为不得影响业务主流程。

## Requirements

### Requirement: 关键业务节点必须留痕

系统 SHALL 在下列节点各产生至少一条日志：需求创建、需求编辑、需求状态流转、审批执行与拒绝、评论新增、字典新增/修改/删除、网关限流拦截、网关路由转发、对话的模型调用与工具调用。日志 MUST 记录该节点的结果（成功或失败）与业务对象标识；MUST NOT 只依赖 HTTP 访问日志或数据库历史表代替。

#### Scenario: 需求流转留下日志

- **WHEN** 对一条处于 REVIEWING 的需求执行 `approve`
- **THEN** 日志中出现该次流转的记录，含需求编号、动作、流转前后状态与操作人

#### Scenario: 限流拦截留下日志

- **WHEN** 客户端在限流窗口内超速请求被网关拦截
- **THEN** 日志中出现限流拦截记录，含命中的规则、限流键与返回的状态码，且该请求不产生转发日志

#### Scenario: 审批拒绝留下日志

- **WHEN** 非审批人尝试执行审批动作被拒
- **THEN** 日志中出现拒绝记录，含需求编号、动作、操作人与拒绝原因（如仅审批人可执行）

### Requirement: 日志可串成一次业务全链

同一请求产生的所有日志 SHALL 携带同一个 `traceId`；带业务对象的日志 SHALL 同时携带业务标识（需求编号或 id）与操作人。运维 MUST 能仅凭 `traceId` 或业务标识检索出该次操作的完整日志序列，无需再查数据库。

#### Scenario: 按 traceId 检索全链

- **WHEN** 取一次「创建需求并提交评审」的响应头 `traceId` 去检索日志
- **THEN** 可检索到创建、提交评审两条业务日志，二者的 `traceId` 相同且均含需求编号

#### Scenario: 按需求编号检索历史

- **WHEN** 以某需求编号为关键词检索日志
- **THEN** 返回该需求自创建以来的全部业务节点日志，按时间可还原流转顺序

### Requirement: 级别口径统一

系统 SHALL 按统一口径分级：关键节点与结论用 `INFO`；参数明细、上游响应摘要、查询条件等排障明细用 `DEBUG`；可恢复的异常降级用 `WARN`；导致请求失败且非用户输入错误的用 `ERROR`。生产默认级别下 MUST 不输出 `DEBUG` 内容。

#### Scenario: 生产级别不落明细

- **WHEN** 以生产配置（业务包级别 `INFO`）启动并完成一次需求创建
- **THEN** 日志中不含该请求的入参明细，只含关键节点日志

#### Scenario: 排障时可下钻

- **WHEN** 将业务包级别调至 `DEBUG` 后重放同一请求
- **THEN** 日志中追加出现入参与查询条件等明细，用于定位具体字段

### Requirement: 日志内容须脱敏

落盘日志 SHALL 经过脱敏处理：`INFO` 及以上级别 MUST NOT 出现手机号、身份证号、姓名、地址等个人信息的原文；任何级别 MUST NOT 输出完整请求体、模型提示词全文、密钥或令牌。需要定位字段问题时，SHALL 以字段名、长度、哈希或掩码形式记录。

#### Scenario: 手机号不出现在 INFO 日志

- **WHEN** 一次请求的入参含手机号 `13812345678` 并触发 INFO 级业务日志
- **THEN** 日志中该号码以掩码形式出现，检索不到明文号码

#### Scenario: 不打印提示词全文

- **WHEN** 对话请求携带系统提示词调用模型
- **THEN** 模型调用日志只含通道、耗时、token 数与是否截断，不含提示词内容

### Requirement: 日志行为不改变业务结果

日志记录 SHALL 是旁路行为：日志构造或输出失败 MUST NOT 导致业务请求失败、事务回滚或响应内容变化；日志 MUST NOT 引入同步远程调用或显著增加请求耗时。

#### Scenario: 日志异常不影响写入

- **WHEN** 业务日志在序列化待记录对象时抛出异常
- **THEN** 需求创建仍返回成功码 0 并落库，响应内容与无异常时一致

#### Scenario: 日志不改变响应

- **WHEN** 同一请求在开启与关闭业务日志两种配置下执行
- **THEN** 两次响应的状态码与响应体一致

### Requirement: 异常日志足以判断故障

失败请求的日志 SHALL 包含 `traceId`、请求路径或业务动作、错误码、异常类型与关键上下文；MUST NOT 只输出无上下文的堆栈。面向用户的响应 MUST NOT 因日志要求而暴露内部异常类型、SQL 或内网地址。

#### Scenario: 未预期异常可定位

- **WHEN** 数据库连接中断导致需求查询失败
- **THEN** 日志含 `traceId`、请求路径、错误码与异常类型，可据此定位到故障环节，而响应体只包含面向用户的中文提示

#### Scenario: 降级不淹没为错误

- **WHEN** 对话历史写入 Redis 失败但本轮对话正常返回
- **THEN** 日志以 `WARN` 记录该降级及其 `traceId`，同一请求不产生 `ERROR` 级日志

### Requirement: 网关路由转发逐请求留痕

网关（独立形态）或单体入口过滤链（单体形态）SHALL 对每个匹配入口前缀并由其分发的请求产生且仅产生一条路由日志，事件名 `gateway.route`，含路由 id、目标标识、HTTP 方法、请求路径、响应状态码与耗时 `costMs`。级别按响应状态：2xx/3xx 用 `INFO`，4xx 用 `WARN`，5xx 用 `ERROR`。运维接口、静态资源、CORS 预检与非 `/api/**` 路径 MUST NOT 产生该日志。

#### Scenario: 正常转发留一条

- **WHEN** 客户端 `GET /api/rdmp/api/v1/requirements` 经入口被分发到 rdmp 能力并返回 200
- **THEN** 日志中恰好一条 `gateway.route`，含 `route=rdmp`、目标标识（单体形态为 `inprocess://rdmp`，独立网关形态为上游地址如 `http://localhost:8084`）、`method=GET`、`path=/api/rdmp/api/v1/requirements`、`status=200` 与非负 `costMs`，且与同请求其它日志共用同一 `traceId`

#### Scenario: 上游失败按状态升级级别

- **WHEN** 入口对一次 `/api/graph/**` 请求返回 500，或对另一次请求返回 400
- **THEN** 前者路由日志级别为 `ERROR`，后者为 `WARN`，两条的 `status` 与实际响应一致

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

同一自然秒内的 `gateway.rate-limit.rejected` 记录数 SHALL 不超过配置上限 `gateway.rate-limit.log-max-per-second`（缺省 20，`0` 表示不限制）；超出上限的拒绝 MUST 仅计数，并在该秒结束后补一条 `gateway.rate-limit.rejected.summary`，含该秒被抑制的条数与累计拒绝数。

#### Scenario: 超限部分合并为汇总行

- **WHEN** 某秒内有 50 次拒绝且上限为 20
- **THEN** 该秒内 `gateway.rate-limit.rejected` 恰好 20 条，另有 1 条 `gateway.rate-limit.rejected.summary` 含 `suppressed=30`

#### Scenario: 上限为 0 时逐条落

- **WHEN** 上限配置为 0，某秒内有 50 次拒绝
- **THEN** 该秒内出现 50 条 `gateway.rate-limit.rejected`，不产生汇总行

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

### Requirement: HTTP 入口层须有必要日志

当 HTTP 端点的入口上下文、本地拒绝或降级分支在下游服务与全局异常处理层均无日志可查时，入口层 SHALL 留下至少一条带 `traceId`、动作、业务标识与结果的日志；下游服务已就同一业务事件打点的，入口层 MUST NOT 重复输出同义事件行。入口层日志 SHALL 遵守既有脱敏、级别与旁路约束，MUST NOT 改变响应内容或状态码。

#### Scenario: 本地拒绝留痕且响应不变

- **WHEN** 对话重命名接口因标题为空直接返回 400，且下游服务未被调用
- **THEN** 日志中出现一条 `WARN`，含本轮 `traceId`、会话标识与拒绝原因，响应状态码与中文提示与启用日志前一致

#### Scenario: 补齐无下游日志的入口上下文

- **WHEN** 需求提交或评审决策接口所调用的工作流服务对同一事件未打业务日志
- **THEN** 日志中出现一条入口 `INFO`，含 `traceId`、流程实例标识、动作与结果，可按 `traceId` 检索到本次操作

#### Scenario: 不与下游事件重复刷屏

- **WHEN** 需求创建接口命中已在服务层打业务事件日志的流程
- **THEN** 入口层不新增同义 `INFO` 事件行，同一 `traceId` 下该业务事件仅出现一条结果日志

### Requirement: 启动结果统一输出

每个启动进程在启动成功（应用就绪）后 SHALL 输出且仅输出一条启动报告，事件名固定为 `service.started`，级别 `INFO`，单行、固定字段顺序：`name=<服务名> port=<实际监听端口> profiles=<生效 profile> costMs=<启动耗时>`。五个服务（独立启动形态）MUST 使用同一份实现与同一 banner，MUST NOT 各自定制格式；单体形态下唯一进程 MUST 输出一条 `name=echannel-agent` 的报告。报告为旁路输出，MUST NOT 改变启动流程、端口或健康检查结果。

#### Scenario: 五个服务各输出一条启动报告

- **WHEN** 依次启动 gateway、app、runtime、rdmp、graph 五个进程
- **THEN** 每个进程日志中各出现且仅出现一条 `service.started`，`name` 分别为 `echannel-agent-gateway`、`echannel-agent`、`echannel-agent-runtime`、`echannel-agent-rdmp`、`echannel-agent-graph`，`port` 与该进程实际可访问端口一致

#### Scenario: 单体进程输出一条启动报告

- **WHEN** 以任意 profile 启动模块化单体唯一可执行包
- **THEN** 该进程日志中出现且仅出现一条 `service.started`，`name=echannel-agent`，`port` 与该进程实际可访问端口一致，且不再出现其他四个服务名的启动报告

#### Scenario: 端口覆盖时报告实际端口

- **WHEN** 以 `--server.port=18081` 启动 app
- **THEN** 报告中为 `port=18081`，不出现 `application.yml` 声明的 8081

#### Scenario: 端口未知时明确标注

- **WHEN** 进程未以 Web 方式启动、不存在运行时 WebServer
- **THEN** `port` 标注为未知（如 `port=unknown`），不填 `0`，也不回落为配置值

#### Scenario: 服务名缺失时按入口类回退

- **WHEN** 某服务未配置 `spring.application.name`
- **THEN** `name` 取该进程主类的简单类名，报告仍输出且四个字段齐全

#### Scenario: profile 与耗时如实反映

- **WHEN** 以 `--spring.profiles.active=prod` 启动某服务
- **THEN** `profiles=prod`，`costMs` 为非负整数且与该次启动的实际耗时一致（允许毫秒级误差）

#### Scenario: 关闭开关后不输出

- **WHEN** 配置 `agent.startup.report.enabled=false` 启动任一服务
- **THEN** 该进程不输出 `service.started` 与自定义 banner，其余启动日志、端口与健康检查与开启时一致

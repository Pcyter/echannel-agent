# Spec Delta

## MODIFIED Requirements

### Requirement: 关键业务节点必须留痕

系统 SHALL 在下列节点各产生至少一条日志：需求创建、需求编辑、需求状态流转、审批执行与拒绝、评论新增、字典新增/修改/删除、单体对话入口限流拦截、对话的模型调用与工具调用。日志 MUST 记录该节点的结果（成功或失败）与业务对象标识；MUST NOT 只依赖 HTTP 访问日志或数据库历史表代替。

#### Scenario: 需求流转留下日志

- **WHEN** 对一条处于 REVIEWING 的需求执行 `approve`
- **THEN** 日志中出现该次流转的记录，含需求编号、动作、流转前后状态与操作人

#### Scenario: 限流拦截留下日志

- **WHEN** 客户端在限流窗口内超速请求被单体入口拦截
- **THEN** 日志中出现 `monolith.rate-limit.rejected` 记录，含命中的规则、限流键与返回的状态码，且该请求不执行模型调用或业务写入

#### Scenario: 审批拒绝留下日志

- **WHEN** 非审批人尝试执行审批动作被拒
- **THEN** 日志中出现拒绝记录，含需求编号、动作、操作人与拒绝原因（如仅审批人可执行）

### Requirement: 出站调用须携带链路标识

系统向模型通道等外部依赖发起调用时 SHALL 在请求头携带本轮 `traceId`，其值 MUST 与入站请求、响应头及本地日志中的 `traceId` 相同，MUST NOT 另造第二套链路标识。调用方在没有 `traceId` 的场景（如后台任务）SHALL 使用统一的占位值，MUST NOT 省略该头。

#### Scenario: 模型通道出站带同一 traceId

- **WHEN** 一次对话经单体入口进入并触发模型调用
- **THEN** 模型侧收到的 `X-Trace-Id` 与响应头、响应信封及本地日志中的 `traceId` 一致，模型侧日志凭该值即可与本轮日志串起来

#### Scenario: 无入站标识时用占位值

- **WHEN** 调用由没有 `traceId` 的后台任务发起
- **THEN** 出站请求仍带 `X-Trace-Id`，值为统一占位（如 `-`），不出现该头缺失

#### Scenario: 已有链路不受影响

- **WHEN** 对话或工作流经进程内调用进入需求平台与问答运行时
- **THEN** 各域日志沿用同一 `traceId`，不出现第二个链路头或改名的头

### Requirement: 启动结果统一输出

单体应用在启动成功（应用就绪）后 SHALL 输出且仅输出一条启动报告，事件名固定为 `service.started`，级别 `INFO`，单行、固定字段顺序：`name=<服务名> port=<实际监听端口> profiles=<生效 profile> costMs=<启动耗时>`。报告 MUST NOT 定制第二套格式，且为旁路输出，MUST NOT 改变启动流程、端口或健康检查结果。

#### Scenario: 五个服务各输出一条启动报告

- **WHEN** 原 gateway、app、runtime、rdmp、graph 五个服务的职责由单体承载并启动至就绪
- **THEN** 日志中出现且仅出现一条 `service.started`，`name=echannel-agent`，`port` 与单体实际可访问端口一致

#### Scenario: 端口覆盖时报告实际端口

- **WHEN** 以 `--server.port=18080` 启动单体应用
- **THEN** 报告中为 `port=18080`，不出现 `application.yml` 声明的 8080

#### Scenario: 端口未知时明确标注

- **WHEN** 进程未以 Web 方式启动、不存在运行时 WebServer
- **THEN** `port` 标注为未知（如 `port=unknown`），不填 `0`，也不回落为配置值

#### Scenario: 服务名缺失时按入口类回退

- **WHEN** 未配置 `spring.application.name`
- **THEN** `name` 取主类的简单类名，报告仍输出且四个字段齐全

#### Scenario: profile 与耗时如实反映

- **WHEN** 以 `--spring.profiles.active=prod` 启动
- **THEN** `profiles=prod`，`costMs` 为非负整数且与该次启动的实际耗时一致（允许毫秒级误差）

#### Scenario: 关闭开关后不输出

- **WHEN** 配置 `agent.startup.report.enabled=false` 启动
- **THEN** 不输出 `service.started` 与自定义 banner，其余启动日志、端口与健康检查与开启时一致

## REMOVED Requirements

### Requirement: 网关路由转发逐请求留痕

**Reason**: 网关模块及 `gateway.route` 逐请求转发日志随网关层移除。
**Migration**: 单体入口不再转发上游，请求直接由唯一 `/api/v1/**` 路由处理；限流与异常日志口径见 `monolith-unified-api`「限流拒绝可审计」与「统一异常出口与响应信封」。

### Requirement: 路由未命中须留痕

**Reason**: `gateway.route.miss` 由网关路由表产生，单体应用无路由表。
**Migration**: 未匹配路径由统一异常出口返回 HTTP 404 + `code=404`，见 `monolith-unified-api`「统一异常出口与响应信封」。

### Requirement: 限流拒绝逐次留痕

**Reason**: 事件名与限流键由网关口径改为单体口径。
**Migration**: 迁移为 `monolith.rate-limit.rejected`，含规则名、限流键、客户端 IP、路径、状态码、业务码与 `traceId`，见 `monolith-unified-api`「限流拒绝可审计」。

### Requirement: 限流拒绝日志须有每秒闸门

**Reason**: 配置键 `gateway.rate-limit.log-max-per-second` 随网关移除。
**Migration**: 迁移为 `agent.rate-limit.log-max-per-second`，事件名 `monolith.rate-limit.rejected` 与 `monolith.rate-limit.rejected.summary`，见 `monolith-unified-api`「限流拒绝可审计」。

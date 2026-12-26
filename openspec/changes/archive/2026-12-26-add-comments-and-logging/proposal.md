# Proposal: 补齐系统注释与 SLF4J 业务日志

## Why

排障时缺"过程证据"。实测现状：`echannel-agent-rdmp` 37 个主代码类只有 5 处日志（全在 MCP 工具里），需求创建/编辑/流转/审批/评论/字典这条主链**一行日志都没有**；`echannel-agent-gateway` 5 个类**零 logger**，限流命中与路由前缀选择全程静默。出了问题只能反查数据库历史表和 HTTP 状态码，判断不了"这笔需求卡在哪一步""这个 429 是谁触发的""上游模型是超时还是返回空"。

注释同样不均衡：core（93 个 Javadoc 块）和 runtime 覆盖较好，而 app 的编排链路、gateway 的过滤器、rdmp 的 service/controller 恰好是最需要说明的地方。

日志基础设施已经具备（三服务共用 `config/logback-common.xml`：`%mask` 脱敏 converter、按天 50MB 滚动、14 天、`[%X{traceId}]` 占位；另有独立 `AUDIT` logger 供 `GuardedModelGateway` 用），因此本次是**往业务代码补有意义的打点**，不是搭框架。

## What Changes

- **rdmp 需求主链补业务日志**：创建（取号结果/重试次数）、编辑（字段 diff 条数、乐观锁失败）、流转（动作、前后状态、审批人校验结论）、审批拒绝原因、评论与字典增删改。每条带 `traceId`、`reqCode`/`id`、`operator`。
- **gateway 补运行日志**：限流命中（规则、键、阈值、实际速率）、路由前缀选择、trace 头注入；不再静默丢弃请求。
- **app 补对话链路缺口**：模型调用（通道、耗时、token、是否截断）、工具调用入参与结果摘要、会话/历史读写失败（现有 14 处保留，只补缺口，不重写）。
- **model 补通道级诊断**：两个通道的空响应、截断、HTTP 非 2xx 打 `warn`/`error`，带状态码与耗时，**不打请求正文**。
- **注释补到公共契约层**：controller/service 公共方法、core 端口、model 网关、config 配置类补类级 Javadoc 与关键方法说明（讲清前置条件、码值、事务边界）；entity/mapper 只补类级职责。复杂分支（状态机流转链、乐观锁、脱敏规则、双运行时协议）补行内注释。
- **附带修复一处真实缺陷**：`RequirementService.java:136` 的 `if (notBlank(type) && !Objects.equals(type, r.getType())) ensureDictCode("REQ_TYPE", type);` 被同行行注释吞掉，编辑需求时改类型不再做字典校验（非法编码可写入）。本次恢复该语句并补回归用例。
- **产出一份运维检索指引**：日志在哪、怎么按 traceId / reqCode / 事件名检索出一次完整业务链。

## Capabilities

### New Capabilities

- `ops-observability`: 运行期业务日志契约——关键业务节点必须有日志、字段与 traceId 可关联、级别策略（INFO 节点 / DEBUG 明细）、脱敏约束、日志失败不得影响业务主流程。

### Modified Capabilities

- `rdmp-requirement-management`: 编辑需求时字典编码校验——`type`/`priority` 发生变更须命中启用中的字典项，否则返回 1006；当前该路径因注释误伤而失效。

## Impact

- **代码**：`echannel-agent-rdmp`（`service/RequirementService`、`service/DictService`、`service/CommentService`、`controller/*`）、`echannel-agent-gateway`（`filter/RateLimitFilter`、`filter/TraceHeaderFilter`）、`echannel-agent-app`（对话编排与工具类）、`echannel-agent-model`（两个通道实现）、`echannel-agent-core`（端口类注释）。
- **接口契约**：无新增/修改端点；唯一外部可见变化是恢复 `PUT /api/v1/requirements/{id}` 对非法 `type` 返回 1006。
- **依赖**：无新增（SLF4J 随 `spring-boot-starter-logging` 已在 classpath，`%mask` 与滚动策略已具备）。
- **日志量**：INFO 节点约 120–160 行打点、DEBUG 约 40–60 行；生产 `com.nxch.agent=INFO`，INFO 级按请求/动作计，单请求新增 2–5 行。
- **与 slim-code-30 的口径关系**：注释不计入有效代码行；新增日志语句会让有效行从 8,926 回升约 160–200（约 +2%）。本次以可观测性为先，不把日志行当作需要再压的对象，也不回改已归档的精简结论。

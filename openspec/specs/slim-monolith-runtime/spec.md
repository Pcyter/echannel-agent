# slim-monolith-runtime Specification

## Purpose

定义精简后单体的运行契约：仓库仅保留唯一可执行包，不存在独立启动类、独立可执行包与 HTTP 回退链路；跨模块调用一律进程内完成，旧前缀入口、限流与路由日志语义保持不变。

## Requirements

### Requirement: 唯一可执行包与无独立启动入口

系统 SHALL 仅由 `echannel-agent-app` 提供可执行入口，全仓库不存在任何服务模块自带的启动类或独立可执行包；其余后端模块 MUST 为普通 jar 库形态，仅被 `echannel-agent-app` 聚合依赖；默认监听 `8080` 并以 `--server.port` 支持端口覆盖。

#### Scenario: 仓库无独立启动类

- **WHEN** 在全部后端模块源码中检索 `@SpringBootApplication` 与独立可执行打包产物
- **THEN** 仅 `echannel-agent-app` 的组装入口满足检索结果，各服务模块 jar 不含启动主类与可执行打包配置

#### Scenario: 单进程启动

- **WHEN** 以 `local` profile 打包并启动唯一可执行包
- **THEN** 仅 `8080` 有后端监听，`GET /actuator/health` 返回 UP，原独立服务端口（8081/8082/8084/8085）无监听

### Requirement: 进程内调用为唯一跨模块调用方式

模块间调用（对话工具访问需求平台、工作流工具访问需求平台、工作流分析委托访问问答运行时）MUST 在单进程内完成，不依赖本地回环 HTTP 或独立服务端口；跨模块业务错误码、写授权默认拒绝、检查点幂等与事务语义 SHALL 保持既有行为。

#### Scenario: 无独立进程时调用仍成功

- **WHEN** 单进程启动且系统中不存在任何独立服务进程，用户经旧前缀入口触发需求创建与工作流分析委托
- **THEN** 调用成功并写入同一数据库，不出现连接独立端口失败的可读失败态

#### Scenario: 协议端点经旧前缀可达

- **WHEN** 客户端请求 `/api/runtime/.well-known/agent-card.json` 与 `/api/graph/a2a`
- **THEN** 响应正常且 AgentCard 地址按 `agent.monolith.public-base-url` 生成，无无前缀直连端点注册

### Requirement: 旧前缀入口与限流语义保持不变

单体入口 SHALL 继续接受 `/api/agent/**`、`/api/rdmp/**`、`/api/graph/**`、`/api/runtime/**` 四类前缀并进程内分发；三前缀共用令牌桶、`/api/rdmp/**` 与 `/actuator/health` 豁免、429 结构化响应、`gateway.route`（`upstream=inprocess://<route>`）/`gateway.route.miss` 日志字段与 `X-User-Id`/`X-Trace-Id` 透传语义 SHALL 与既有 `monolith-runtime` 和 `gateway-rate-limit` 规格一致。

#### Scenario: 四类前缀与 404

- **WHEN** 客户端分别请求四类旧前缀入口，以及未匹配前缀的 `/api/unknown/**`
- **THEN** 四类请求分发成功，未知前缀返回 404 并产生一条 `gateway.route.miss`

#### Scenario: 限流拒绝结构

- **WHEN** 三前缀共用令牌桶耗尽后请求 `/api/agent/**`
- **THEN** 返回 429，响应体 JSON 含非零 `code`、中文「请求过于频繁」语义 `message` 与响应头一致的 `traceId`，并产生 `gateway.rate-limit.rejected` 日志

### Requirement: 配置与文档收敛

各模块的配置资源 SHALL 收敛为单一持有方：静态配置键集中于 `echannel-agent-app` 根配置，日志与脱敏配置由 `echannel-agent-common` 统一提供；`README.md`、`docs/ARCHITECTURE.md` 与根 `spec.md` 中描述独立启动、独立可执行包与多进程演示的内容 SHALL 移除，模块表与拓扑 SHALL 反映「唯一可执行包 + 库形态服务模块」的形态。

#### Scenario: 无多进程描述残留

- **WHEN** 检索 README、docs 与 spec.md 中「独立启动」「exec」「多进程/多端口演示」相关表述
- **THEN** 除历史归档记录与明确标注的历史快照外无现行结论性描述，模块表不含独立可执行包列项

# Spec Delta

## ADDED Requirements

### Requirement: 启动结果统一输出

每个服务在启动成功（应用就绪）后 SHALL 输出且仅输出一条启动报告，事件名固定为 `service.started`，级别 `INFO`，单行、固定字段顺序：`name=<服务名> port=<实际监听端口> profiles=<生效 profile> costMs=<启动耗时>`。五个服务 MUST 使用同一份实现与同一 banner，MUST NOT 各自定制格式；报告为旁路输出，MUST NOT 改变启动流程、端口或健康检查结果。

#### Scenario: 五个服务各输出一条启动报告

- **WHEN** 依次启动 gateway、app、runtime、rdmp、graph 五个进程
- **THEN** 每个进程日志中各出现且仅出现一条 `service.started`，`name` 分别为 `echannel-agent-gateway`、`echannel-agent`、`echannel-agent-runtime`、`echannel-agent-rdmp`、`echannel-agent-graph`，`port` 与该进程实际可访问端口一致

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

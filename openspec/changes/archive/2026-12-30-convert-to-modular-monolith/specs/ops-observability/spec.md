# Spec Delta

## MODIFIED Requirements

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

### Requirement: 启动结果统一输出

每个启动进程在启动成功（应用就绪）后 SHALL 输出且仅输出一条启动报告，事件名固定为 `service.started`，级别 `INFO`，单行、固定字段顺序：`name=<服务名> port=<实际监听端口> profiles=<生效 profile> costMs=<启动耗时>`。五个服务（独立启动形态）MUST 使用同一份实现与同一 banner，MUST NOT 各自定制格式；单体形态下唯一进程 MUST 输出一条 `name=echannel-agent` 的报告。报告为旁路输出，MUST NOT 改变启动流程、端口或健康检查结果。

#### Scenario: 五个服务各输出一条启动报告

- **WHEN** 依次启动 gateway、app、runtime、rdmp、graph 五个进程
- **THEN** 每个进程日志中各出现且仅出现一条 `service.started`，`name` 分别为 `echannel-agent-gateway`、`echannel-agent`、`echannel-agent-runtime`、`echannel-agent-rdmp`、`echannel-agent-graph`，`port` 与该进程实际可访问端口一致

#### Scenario: 单体进程输出一条启动报告

- **WHEN** 以任意 profile 启动模块化单体唯一可执行包
- **THEN** 该进程日志中出现且仅出现一条 `service.started`，`name=echannel-agent`，`port` 与该进程实际可访问端口一致，且不再出现其他四个服务名的启动报告

#### Scenario: 端口覆盖时报告实际端口

- **WHEN** 以 `--server.port=18080` 启动单体可执行包
- **THEN** 报告中为 `port=18080`，不出现 `application.yml` 声明的 8080

#### Scenario: 端口未知时明确标注

- **WHEN** 进程未以 Web 方式启动、不存在运行时 WebServer
- **THEN** `port` 标注为未知（如 `port=unknown`），不填 `0`，也不回落为配置值

#### Scenario: 服务名缺失时按入口类回退

- **WHEN** 某进程未配置 `spring.application.name`
- **THEN** `name` 取该进程主类的简单类名，报告仍输出且四个字段齐全

#### Scenario: profile 与耗时如实反映

- **WHEN** 以 `--spring.profiles.active=prod` 启动某进程
- **THEN** `profiles=prod`，`costMs` 为非负整数且与该次启动的实际耗时一致（允许毫秒级误差）

#### Scenario: 关闭开关后不输出

- **WHEN** 配置 `agent.startup.report.enabled=false` 启动任一进程
- **THEN** 该进程不输出 `service.started` 与自定义 banner，其余启动日志、端口与健康检查与开启时一致

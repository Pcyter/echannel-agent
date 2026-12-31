# Spec Delta

## Purpose

定义后端收敛为单一 Maven 模块、单一 Spring Boot 进程与单一可执行 jar 后的部署、配置、日志与启动报告行为，使构建、启动和排障只需面对一个应用实例。

## ADDED Requirements

### Requirement: 单一构建产物与单一进程

后端 SHALL 由唯一 Maven 模块构建产出唯一可执行 jar；运行时 SHALL 只启动一个 Spring Boot 进程并只监听一个 HTTP 端口（默认 `8080`，可由 `--server.port` 或 `SERVER_PORT` 覆盖），MUST NOT 再监听 8081、8082、8084、8085 等独立服务端口或要求同时启动多个进程。

#### Scenario: 构建与启动单体

- **WHEN** 在仓库根执行 Maven 打包并以 `java -jar target/echannel-agent.jar` 启动
- **THEN** 仅产出一个可执行 jar，且只有一个 Java 进程在唯一端口提供 `/actuator/health` 与全部业务接口

#### Scenario: 覆盖监听端口

- **WHEN** 以 `--server.port=18080` 启动
- **THEN** 全部业务接口、健康检查与启动报告均指向 18080，其它旧端口无监听

### Requirement: 单一启动入口与启动报告

系统 SHALL 只有一个 Spring Boot 主类作为启动入口，应用就绪后 SHALL 输出且仅输出一条 `service.started`（`INFO`，单行固定字段 `name=... port=... profiles=... costMs=...`），MUST NOT 出现多个启动入口或多条启动报告。

#### Scenario: 启动报告唯一且字段齐全

- **WHEN** 单体应用启动就绪
- **THEN** 日志中恰好一条 `service.started`，`name` 为 `echannel-agent`，`port` 为实际监听端口，`profiles` 与 `costMs` 如实反映本次启动

#### Scenario: 关闭启动报告开关

- **WHEN** 配置 `agent.startup.report.enabled=false` 启动
- **THEN** 不输出 `service.started` 与自定义 banner，其余启动流程、端口与健康检查不变

### Requirement: 统一配置与环境参数

系统 SHALL 只保留一份主配置文件与一份共享配置资源集合，合并原各服务的模型通道、守门、会话、对话历史、工作流检查点、数据源与 Redis 配置；既有的环境变量口径（`DASHSCOPE_API_KEY`、`NEWLAND_AUTH_TOKEN`、`AGNES_API_KEY`、`RDMP_DB_*`、`REDIS_*`、`LOG_DIR`）SHALL 继续生效，同一配置项 MUST NOT 出现相互冲突的多份定义。

#### Scenario: 激活模型 profile

- **WHEN** 以 `--spring.profiles.active=newland` 并注入 `NEWLAND_AUTH_TOKEN` 启动
- **THEN** 模型通道按 `newland` 生效，守门、会话与数据源配置均来自同一份配置且无缺失

#### Scenario: 生产 profile 切 Redis 会话

- **WHEN** 以 `--spring.profiles.active=prod` 启动并配置 Redis 连接
- **THEN** 会话存储切至 Redis，模型通道与日志级别按生产配置生效

### Requirement: 统一日志与链路上下文

系统 SHALL 只保留一份 `logback-spring.xml` 与一份日志脱敏 converter 注册；所有日志 SHALL 使用统一的 `%mask` 脱敏与 `[%X{traceId}]` 占位符，并由唯一入口过滤器把 `traceId` 写入日志 MDC；MUST NOT 存在多个同形 `TraceIdFilter` 或重复的 `%mask` 注册。

#### Scenario: 同一请求全链同 traceId 且脱敏

- **WHEN** 一次包含手机号 `13812345678` 的对话请求完成，并触发需求查询与模型调用
- **THEN** 该请求所有日志的 `traceId` 相同且非空，INFO 及以上日志中不出现明文手机号

### Requirement: 优雅停机与健康检查

单体应用 SHALL 在唯一端口提供 `/actuator/health`、`/actuator/info` 与 `/actuator/metrics`，并启用优雅停机；健康检查 MUST NOT 依赖已下线的独立服务端口。

#### Scenario: 健康检查反映单体可用性

- **WHEN** 单体应用就绪后请求 `GET /actuator/health`
- **THEN** 返回 `{"status":"UP"}`，无需检查其它进程端口

# 取证：日志落盘到项目根 logs/（Luna 未启用，以日志片段代截图）

- 时间：2026-12-13 09:49
- 启动方式：`mvn -q -DskipTests package -pl echannel-agent-app -am` 后 `bash scripts/run-local.sh newland`（jar 内含 `BOOT-INF/classes/logback-spring.xml`）

## 项目根 logs/ 目录

```
logs/
  echannel-agent-8081.log   ← run-local.sh 启动的 8081 实例
  echannel-agent-8082.log   ← --server.port=8082 (agnes) 第二实例
```

## logs/echannel-agent-8081.log 首行（含 traceId 列 []，从 jar 启动，工作目录=git 根）

```
2026-12-13 09:49:41.890 INFO  [] com.nxch.agent.app.AgentApplication - Starting AgentApplication using Java 21.0.4 with PID 15324 (E:\workspace\echannel-agent\echannel-agent-app\target\echannel-agent.jar started by rxw in E:\workspace\echannel-agent)
```

启动完成行：

```
echannel-agent 已启动，端口: 8081
```

## logs/echannel-agent-8082.log（端口命名隔离）

```
echannel-agent 已启动，端口: 8082
```

`grep -c '8082' logs/echannel-agent-8081.log` = 0（两实例零串写）。

## 控制台（/tmp/run8081.out，pattern 与 application.yml 一致，DEBUG 可见）

```
2026-12-13 09:49:41.890 INFO  [] com.nxch.agent.app.AgentApplication - Starting AgentApplication ...
2026-12-13 09:49:41.894 DEBUG [] com.nxch.agent.app.AgentApplication - Running with Spring Boot v4.0.8, Spring v7.0.9
```

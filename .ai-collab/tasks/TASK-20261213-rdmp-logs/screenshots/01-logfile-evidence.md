# 取证：rdmp 日志落盘且带 traceId（Luna 未启用，以日志片段代截图）

- 时间：2026-12-13 10:18
- 启动方式：`java -cp echannel-agent-rdmp/target/classes;<deps> com.nxch.agent.rdmp.RdmpApplication --server.port=8085`
  （说明：模块整包 mvn 编译被 BE-02 在途未完成的 service 层阻断，非本任务改动问题；本任务改动经 javac 定向编译 + IDE 已有 classes 验证，改动仅 TraceContext.java + logback-spring.xml）

## 项目根 logs/ 目录

```
logs/
  echannel-agent-8081.log        ← app 实例（前一任务）
  echannel-agent-8082.log        ← app 实例（前一任务）
  echannel-agent-rdmp-8085.log   ← 本任务：rdmp，端口命名
```

## logs/echannel-agent-rdmp-8085.log 启动行

```
2026-12-13 10:18:42.619 INFO  [] o.s.boot.tomcat.TomcatWebServer - Tomcat started on port 8085 (http) with context path '/'
2026-12-13 10:18:42.634 INFO  [] com.nxch.agent.rdmp.RdmpApplication - Started RdmpApplication in 6.499 seconds (process running for 7.203)
```

## 请求线程 traceId（curl -H "X-Trace-Id: verify-rdmp-mdc-002" /api/v1/projects，MDC 同步生效）

```
2026-12-13 10:19:10.098 INFO  [verify-rdmp-mdc-002] com.zaxxer.hikari.HikariDataSource - HikariPool-1 - Starting...
2026-12-13 10:19:10.127 INFO  [verify-rdmp-mdc-002] com.zaxxer.hikari.HikariDataSource - HikariPool-1 - Start completed.
```

- /api/v1/ping 响应头 `X-Trace-Id: verify-rdmp-mdc-001` 原样回显（既有契约未回归）
- 控制台行格式与文件一致（含 `[traceId]` 列），级别仍由 application.yml 控制

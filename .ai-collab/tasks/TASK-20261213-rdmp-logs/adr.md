# ADR：rdmp 模块日志落盘

## 背景

app 模块已落盘（TASK-20261212-logback-logs），但 rdmp（方案 C 独立部署 8084）无 logback 配置。且 rdmp 的 `TraceContext` 是纯 ThreadLocal，logback pattern 的 `%X{traceId}` 恒为空。

## 决策

1. 复制 app 同构的 `logback-spring.xml` 到 `echannel-agent-rdmp/src/main/resources/`，文件名 `echannel-agent-rdmp-${server.port}.log`（默认 8084），目录 `logs/`（相对工作目录=git 根），`LOG_DIR` 可覆盖。
2. `TraceContext.set/clear` 同步 `MDC.put/remove("traceId")`——不改 TraceIdFilter 与调用方，请求线程内日志自动带 traceId。
3. 白名单已含 `echannel-agent-rdmp/**/*`（BE-01 提交），本任务无需扩白名单。

## 后果

- 正向：rdmp 日志持久化且带链路号，与 app 日志同目录、命名可区分。
- 负向/风险：与 BE-02 会话并行工作，application.yml 由其在途修改，本任务刻意不碰；MDC 在非请求线程（定时任务等）为空属预期。

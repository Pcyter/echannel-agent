# 接口契约：rdmp 日志落盘

## 端点清单

无接口变更（N/A）。仅新增 `echannel-agent-rdmp/src/main/resources/logback-spring.xml` 与 `TraceContext` 的 MDC 同步（行为：日志行的 traceId 列由恒空变为请求线程内可见；对外 HTTP 契约不变，响应头 X-Trace-Id 逻辑未动）。

## 配置面说明（替代接口契约）

| 配置项 | 值 | 说明 |
|---|---|---|
| 日志目录 | `${LOG_DIR:-logs}` | 与 app 模块一致，git 根 logs/ |
| 文件名 | `echannel-agent-rdmp-${server.port}.log` | 默认 8084 |
| 滚动 | 50MB/文件，按天，保留 14 天，总量 1GB，`.gz` | 与 app 同构 |
| pattern | 含 `[%X{traceId}]` | TraceContext.set 已同步 MDC |

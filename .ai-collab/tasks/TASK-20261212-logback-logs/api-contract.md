# 接口契约：logback 日志落盘

## 端点清单

无接口变更（N/A）。本任务只新增日志配置文件 `echannel-agent-app/src/main/resources/logback-spring.xml` 与 `.gitignore` 一行，不触及任何 HTTP 端点、数据结构或对外契约。

## 配置面说明（替代接口契约）

| 配置项 | 值 | 说明 |
|---|---|---|
| 日志目录 | `${LOG_DIR:-logs}`（相对工作目录） | 规范启动（run-local.sh）下即 git 根 `logs/` |
| 文件名 | `echannel-agent-${server.port}.log` | 端口取自 Spring 环境，含 `--server.port` 命令行覆盖 |
| 滚动 | 50MB/文件，按天，保留 14 天，总量 1GB，`.gz` 压缩 | SizeAndTimeBasedRollingPolicy |
| pattern | 含 `[%X{traceId}]` | 控制台 pattern 仍由 application.yml 提供 |

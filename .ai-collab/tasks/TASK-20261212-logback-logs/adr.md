# ADR：logback 日志落盘到项目根 logs/

## 背景

项目此前只有控制台日志（`application.yml` 的 `logging.level.*` + `logging.pattern.console`），无落盘。需要新增 logback 配置，日志文件写入项目根目录 `logs/`。约束：
- 现有 console pattern 带 MDC `traceId`，不能丢；
- 本地常驻 8081/8082/8083 三个实例（`scripts/run-local.sh` 均 cd 到 git 根后 `java -jar`）；
- 白名单禁改 pom。

## 决策

1. 新建 `echannel-agent-app/src/main/resources/logback-spring.xml`（Spring Boot 原生识别，logback 由 starter 传递引入，无需改依赖）。
2. 文件名带端口：`<springProperty source="server.port">` → `logs/echannel-agent-${serverPort}.log`。三实例共用一个文件时，多进程并发写与滚动会互相破坏。
3. 日志目录用相对路径 `logs/`，同时提供 `LOG_DIR` 环境变量覆盖：规范启动方式（run-local.sh / README 的 java -jar）工作目录即 git 根；IDE 直启若工作目录不同，用 LOG_DIR 显式指定。
4. CONSOLE appender 的 pattern 引用 `${CONSOLE_LOG_PATTERN:-默认值}`，让 `application.yml` 的 `logging.pattern.console` 继续生效；`logging.level.*` 留在 yml（Spring 的 LoggingSystem 注入级别，与自定义 XML 兼容）。
5. 滚动策略 `SizeAndTimeBasedRollingPolicy`：单文件 50MB、保留 14 天、总量上限 1GB、历史压缩 `.gz`；`.gitignore` 追加 `logs/`（原 `*.log` 盖不住 `.gz`）。

## 后果

- 正向：日志持久化，三实例互不干扰，控制台行为与现状完全一致，配置一处可查。
- 负向/风险：依赖"启动时工作目录 = git 根"的约定，偏离该约定的启动方式需设 LOG_DIR；滚动压缩仅静态声明，真实滚动未在验收中触发。

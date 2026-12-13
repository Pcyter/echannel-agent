# 测试报告：logback 日志落盘到项目根 logs/

执行时间：2026-12-13 09:49（Terra；Luna 未启用，取证以日志片段 + 命令输出承担）

| 场景 | 结果 | 证据 |
|---|---|---|
| 1. 启动后日志落盘到项目根 logs/ | PASS | `logs/echannel-agent-8081.log` 存在于 git 根；含 `echannel-agent 已启动，端口: 8081`；行格式带 `[traceId]` 列（screenshots/01-logfile-evidence.md） |
| 2. 控制台输出不回归 | PASS | stdout 行与 application.yml 的 `logging.pattern.console` 逐字符一致（含 `[]` traceId 列）；`com.nxch.agent` DEBUG 行可见，级别仍由 yml 控制 |
| 3. 多实例日志文件隔离 | PASS | `--server.port=8082` 实例写 `logs/echannel-agent-8082.log`；`grep -c 8082 logs/echannel-agent-8081.log` = 0 |
| 4. 滚动策略已声明 | PASS（静态） | logback-spring.xml 声明 maxFileSize=50MB / maxHistory=14 / totalSizeCap=1GB / `.log.gz` 归档；真实滚动未触发，如实标注 |

验证路径：`mvn -q -DskipTests package -pl echannel-agent-app -am` → jar 内含 `BOOT-INF/classes/logback-spring.xml` → `bash scripts/run-local.sh newland`（8081）与 `java -jar ... --spring.profiles.active=agnes --server.port=8082`（8082）双实例并启后核对文件。

静态检查（check_contract）：PASS，验收场景 4 条。

遗留（不在本任务范围）：`echannel-agent-rdmp`（8084 独立部署模块）无 logback-spring.xml，其日志当前不落盘；且该模块不在 path-whitelist allow 列表内，如需覆盖需先扩白名单再立新任务。

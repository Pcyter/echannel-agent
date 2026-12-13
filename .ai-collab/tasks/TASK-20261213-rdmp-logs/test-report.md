# 测试报告：rdmp 模块日志落盘到项目根 logs/

执行时间：2026-12-13 10:18（Terra；Luna 未启用，取证以日志片段承担）

| 场景 | 结果 | 证据 |
|---|---|---|
| 1. 日志落盘且文件名区分模块与端口 | PASS | git 根 `logs/echannel-agent-rdmp-8085.log`，含 `Started RdmpApplication` / `Tomcat started on port 8085` |
| 2. 请求线程日志带 traceId | PASS | `curl -H "X-Trace-Id: verify-rdmp-mdc-002"` 后，请求期日志行 `[verify-rdmp-mdc-002]` 与请求头一致（MDC 同步生效）；`/api/v1/ping` 响应头 X-Trace-Id 回显未回归 |
| 3. 控制台输出不回归 | PASS | stdout 行格式含 `[traceId]` 列，级别仍由 application.yml 控制 |
| 4. 滚动策略已声明 | PASS（静态） | logback-spring.xml 声明 50MB/14 天/1GB/.gz；真实滚动未触发，如实标注 |

## 验证方式说明（如实记录）

模块整包 `mvn package` 被 **BE-02 在途未完成的 service 层**（`ProjectService.java:75 selectMapsByQuery 找不到符号`，非本任务文件）阻断。
本任务改动（TraceContext.java + logback-spring.xml）以 javac 定向编译进 `target/classes` 后从 classes 启动验证；
待 BE-02 完成后整包编译自动覆盖，无需返工。

另：mvn 依赖解析需临时绕行不可达的 cmcc-devops 镜像（`mvn -s` 同 id 覆盖 mirrorOf），未改动任何全局/用户 Maven 配置。

## 静态检查

check_contract：PASS，验收场景 4 条。

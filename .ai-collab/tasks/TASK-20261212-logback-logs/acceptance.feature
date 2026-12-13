Feature: logback 日志落盘到项目根 logs/

  Background:
    Given 项目已构建出 echannel-agent-app/target/echannel-agent.jar
    And 规范启动方式为 scripts/run-local.sh（启动前 cd 到 git 根）

  Scenario: 启动后日志落盘到项目根 logs/
    When  执行 bash scripts/run-local.sh newland 启动应用
    Then  git 根目录出现 logs/echannel-agent-8081.log
    And   文件中包含启动日志（"已启动，端口: 8081"）且日志行带 [traceId] 列

  Scenario: 控制台输出不回归
    When  应用启动并产生日志
    Then  stdout 的 pattern 仍为 application.yml 的 logging.pattern.console（含 [traceId]）
    And   com.nxch.agent 包的 DEBUG 日志仍可见（级别仍由 yml 控制）

  Scenario: 多实例日志文件隔离
    When  另以 --spring.profiles.active=agnes --server.port=8082 启动第二个实例
    Then  git 根 logs/ 下出现独立的 echannel-agent-8082.log
    And   8082 实例日志不写入 8081 的日志文件

  Scenario: 滚动策略已声明
    When  静态检查 logback-spring.xml
    Then  声明了 maxFileSize=50MB、maxHistory=14、totalSizeCap=1GB 与 .gz 压缩归档
    And   真实滚动/压缩行为不在本次验收范围内（如实标注，不伪称已触发）

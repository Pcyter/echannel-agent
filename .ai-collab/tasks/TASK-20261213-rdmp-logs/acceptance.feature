Feature: rdmp 模块日志落盘到项目根 logs/

  Background:
    Given echannel-agent-rdmp 已构建
    And 工作目录为 git 根

  Scenario: 启动后日志落盘且文件名区分模块与端口
    When  以 --server.port=8085 启动 rdmp 应用
    Then  git 根 logs/ 下出现 echannel-agent-rdmp-8085.log
    And   文件中含 rdmp 应用启动日志行

  Scenario: 请求线程日志带 traceId
    When  携带自定义 trace 头请求 /ping
    Then  logs/echannel-agent-rdmp-8085.log 中对应请求的日志行 [traceId] 列非空且与请求头一致

  Scenario: 控制台输出不回归
    When  应用启动并产生日志
    Then  stdout 行格式含 [traceId] 列，级别仍由 application.yml 控制

  Scenario: 滚动策略已声明
    When  静态检查 logback-spring.xml
    Then  声明 maxFileSize=50MB、maxHistory=14、totalSizeCap=1GB 与 .gz 归档
    And   真实滚动不在验收范围（如实标注）

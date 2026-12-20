Feature: 共享配置模块与日志脱敏

  Background:
    Given Maven 多模块工程可正常构建，echannel-agent-config 已安装到本地仓库

  Scenario: S1 config 模块可独立编译为 jar（含 converter）
    Given config 模块 pom 无主类、无 spring-boot repackage
    When 执行 mvn -pl echannel-agent-config -am install
    Then BUILD SUCCESS，target 产出 echannel-agent-config-1.0.0-SNAPSHOT.jar
    And jar 内包含 config/datasource.yml、config/redis.yml、config/logging.yml、config/logback-common.xml
    And jar 内包含 MaskingMessageConverter.class 与 LogMasker.class

  Scenario: S2 功能配置文件放 config 子路径而非 classpath 根
    Given config jar 资源清单
    When 检查 jar 内路径
    Then 不存在根 application.yml / logback-spring.xml
    And 三类功能配置位于 config/ 子路径

  Scenario: S3 各服务按功能 import 对应配置
    Given app / gateway / rdmp 的 application.yml
    When 检查 spring.config.import
    Then 三者均声明 classpath:config/logging.yml
    And app 另声明 classpath:config/redis.yml
    And rdmp 另声明 classpath:config/datasource.yml
    And gateway 不声明 datasource/redis

  Scenario: S4 差异化键保留在各服务、不被功能文件覆盖
    Given spring.config.import 导入文档优先级高于服务自身 application.yml
    When 检查三服务 application.yml
    Then logging.level.* 差异（app/gateway/rdmp）仍在各自文件
    And rdmp 的 show-details=when_authorized 安全口径仍留在 rdmp 自身文件
    And agent.* 模型通道、gateway 路由表、profile 变体仍在各自文件
    And app/rdmp 的 spring.data.redis / spring.datasource 段已删除（不重复声明）

  Scenario: S5 logback 片段被两个服务 include 且保留专有前缀
    Given app/rdmp 的 logback-spring.xml 为薄壳
    When 检查 include 与属性声明
    Then 二者均 include config/logback-common.xml
    And app 的 LOG_FILE_BASE=echannel-agent、默认端口 8081
    And rdmp 的 LOG_FILE_BASE=echannel-agent-rdmp、默认端口 8084
    And gateway 有独立 logback-spring.xml 薄壳，仅控制台、不落盘

  Scenario: S6 全量编译与测试通过
    Given 所有 pom 与配置改造完成
    When 执行 mvn -DskipTests compile 与 mvn test
    Then BUILD SUCCESS，全量测试无回归失败（含 12 条脱敏相关用例）

  Scenario: S7 上轮 6 文件全量迁移已撤回
    Given 上一轮把 application*.yml 全量迁入 config 的改动
    When 检查当前各服务 resources 与 config 模块
    Then 6 个 application*.yml 已移回各服务，内容为完整配置（非薄引导）
    And config 模块不存在 config/app/、config/gateway/、config/rdmp/ 目录
    And 探针测试 ConfigImportProfileTest / ConfigImportAgnesProfileTest 已删除

  Scenario: S8 日志脱敏按级别生效（单测口径）
    Given LogMaskerTest / MaskingMessageConverterTest
    When 对姓名/地址/号码/身份证四类字段分别调用 mask
    Then 四类字段均被脱敏，原文不出现
    And DEBUG/TRACE 级别 converter 原样返回
    And INFO/WARN/ERROR 级别 converter 返回脱敏文本

  Scenario: S9 日志脱敏端到端取证（真实 logback 配置）
    Given 独立 java 程序加载真实 config/logback-common.xml
    When 以 INFO 与 DEBUG 各打印一条含四类敏感字段的日志
    Then INFO 输出为 张** / 138****5678 / 640*************34（脱敏）
    And DEBUG 输出为完整原文（姓名张三丰、手机13812345678、身份证640102199001011234 不变）

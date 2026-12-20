# Sol 实现报告：共享配置模块与日志脱敏

| 字段 | 值 |
|---|---|
| task_id | TASK-20261220-config-module |
| 完成时间 | 2026-12-20 |
| 实现范围 | config 模块 + 4 pom 改造 + 三类功能配置抽取 + 日志脱敏 converter |

## 改动清单

| 文件 | 改动 |
|---|---|
| `echannel-agent-config/pom.xml` | 增加 logback-classic(provided) + spring-boot-starter-test(test) 依赖 |
| `config/datasource.yml`（新增） | rdmp 的 MySQL 数据源参数（含 hikari、环境变量占位） |
| `config/redis.yml`（新增） | app 的 Redis 连接参数（环境变量占位） |
| `config/logging.yml`（新增，由 common-application.yml 改名） | 三服务统一日志格式，末尾 `%msg`→`%mask` |
| `config/logback-common.xml` | 注册 `%mask` conversionRule；CONSOLE/FILE pattern 用 `%mask` |
| `config/log/LogMasker.java`（新增） | 四类脱敏正则：身份证/手机/座机/带标签号码/姓名/地址 |
| `config/log/MaskingMessageConverter.java`（新增） | logback MessageConverter，按级别判断 DEBUG/TRACE 原文、INFO/WARN/ERROR 脱敏 |
| `config/log/LogMaskerTest.java` + `MaskingMessageConverterTest.java`（新增） | 12 条单测覆盖四类字段 + 级别开关 |
| `pom.xml` + `echannel-agent-{app,gateway,rdmp}/pom.xml` | 根 pom 增列 config module/dependencyManagement；三服务增加 config 依赖 |
| `echannel-agent-{app,gateway,rdmp}/application.yml` | 按功能 import：三服务 logging.yml，app 加 redis.yml，rdmp 加 datasource.yml；删除已抽取段 |
| `echannel-agent-{app,rdmp}/logback-spring.xml` | 薄壳，include 公共片段，保留端口/前缀 |
| `echannel-agent-gateway/logback-spring.xml`（新增） | 薄壳，仅控制台、不落盘，注册 `%mask` |

## 关键设计取舍

- **撤回上轮全量迁移**：用户明确要求撤回 6 个 application*.yml 的全量迁入，本轮仅按功能抽取 db/redis/log 三类，application 文件保留在各服务。
- **import 优先级**：导入文档优先级高于服务自身文件，故功能文件只放"抽取后无需服务侧覆盖"的键；差异化键（logging.level、management、agent.*、路由、profile）留在各服务。
- **脱敏放 config 模块**：gateway/rdmp 不依赖 core，converter 必须在三服务都依赖的 config 模块；正则口径沿用 core DefaultMasker（身份证前3后2、手机前3后4），补充姓名/地址。
- **级别开关**：converter 按 `ILoggingEvent.getLevel()` 判断，DEBUG/TRACE 原样输出（便于排查），INFO/WARN/ERROR 脱敏。
- **gateway 补 logback 薄壳**：原无 logback 配置，logging.yml 的 `%mask` 需 conversionRule 注册；薄壳保持"只控制台、不落盘"原行为。

## 自检结果

- `mvn -DskipTests compile`：PASS
- `mvn test`：PASS（77 用例，0 失败/0 错误/0 跳过，含 12 条脱敏用例）
- config jar 干净构建（单独 clean 去除上轮残留的 config/{app,gateway,rdmp}/ 孤儿文件）：仅 datasource.yml/redis.yml/logging.yml/logback-common.xml + 2 个 class
- 端到端脱敏取证：独立 java 加载真实 logback-common.xml，INFO 输出脱敏、DEBUG 输出原文（见 evidence）

详见 `test-report.md` 与 `evidence/build-and-tests.json`。

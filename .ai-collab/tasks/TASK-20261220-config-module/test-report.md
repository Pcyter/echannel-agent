# 测试报告：共享配置模块与日志脱敏

| 字段 | 值 |
|---|---|
| task_id | TASK-20261220-config-module |
| 执行时间 | 2026-12-20 |
| 测试人 | Terra（静态验收） |

## 执行结果

| 项 | 命令 | 结果 |
|---|---|---|
| 全量编译 | `mvn -q -DskipTests compile` | PASS（exit=0） |
| 全量测试 | `mvn -q test` | PASS（tests=77, errors=0, failures=0, skipped=0） |
| config 模块打包 | `mvn -q -pl echannel-agent-config clean package` | PASS（单独 clean 去除上轮残留，jar 干净） |
| jar 资源路径 | `jar tf ...echannel-agent-config...jar` | PASS（仅 datasource.yml/redis.yml/logging.yml/logback-common.xml + 2 class，无根 application.yml、无 config/{app,gateway,rdmp}/ 孤儿目录） |
| 脱敏单测 | `LogMaskerTest` | PASS（7 条：身份证/手机/座机/带标签姓名/地址/号码/纯文本） |
| 级别开关单测 | `MaskingMessageConverterTest` | PASS（5 条：DEBUG/TRACE 原文，INFO/WARN/ERROR 脱敏） |
| 端到端脱敏取证 | 独立 java 加载真实 logback-common.xml | PASS（INFO 脱敏、DEBUG 原文，见下） |
| Spring 上下文启动 | `@SpringBootTest` AgentApplicationTests | PASS（证明新 import 与 `%mask` 运行时解析成功） |

## 端到端脱敏取证（真实 logback 配置）

独立 java 程序以 `logback-common.xml` 为配置，打印一条含四类敏感字段的日志：

```
INFO  ... INFO 姓名：张** 手机 138****5678 身份证 640*************34
DEBUG ... DEBUG 姓名：张三丰 手机 13812345678 身份证 640102199001011234
```

INFO 行四类字段全部脱敏；DEBUG 行完整原文不变。证明 `%mask` conversionRule + converter + masker 联动正确，且 DEBUG 不受影响。

## 验收场景对照

| 场景 | 结论 | 依据 |
|---|---|---|
| S1 config 模块编译为 jar（含 converter） | PASS | 打包成功，jar 含 2 class + 4 配置，无主类无 repackage |
| S2 功能配置放 config 子路径 | PASS | jar tf 仅见 config/ 子路径 |
| S3 各服务按功能 import | PASS | 三服务 logging.yml；app+redis.yml；rdmp+datasource.yml |
| S4 差异化键不被覆盖 | PASS | logging.level/agent.*/路由/profile 仍在各服务，已抽取段已删除 |
| S5 logback include 且保留前缀 | PASS | app/rdmp include 公共片段；gateway 独立薄壳仅控制台 |
| S6 全量编译与测试通过 | PASS | 77 用例全过 |
| S7 上轮全量迁移已撤回 | PASS | 6 个 application 回各服务完整配置，config/{svc}/ 目录与探针测试已删 |
| S8 脱敏按级别生效（单测） | PASS | 12 条脱敏用例覆盖四类字段 + 级别开关 |
| S9 脱敏端到端取证 | PASS | INFO 脱敏、DEBUG 原文，见上 |

## 备注

- `mvn clean` 全量因 target 被占用失败（非代码问题）；config 模块单独 clean 成功，已去除上轮残留的孤儿配置。
- 配置重构需重新构建并重启服务才会生效。
- 上一轮遗留：常驻的 8080/8081/8084/5173 服务此前已不可达（探测 000）；本轮未主动停止任何常驻服务，仅使用并关闭了临时实例。
- 证据见 `evidence/build-and-tests.json`。

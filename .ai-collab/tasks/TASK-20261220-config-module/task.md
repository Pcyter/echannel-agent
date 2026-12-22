# 任务卡：共享配置模块（config 模块统一管理）

| 字段 | 值 |
|---|---|
| task_id | TASK-20261220-config-module |
| 日期 | 2026-12-20 |
| 负责人（Opus） | 小庞（Opus 位） |
| 档位 | L |
| 类型 | 重构（配置集中化 + 日志脱敏） |
| 状态 | 已放行 |
| 关联需求 | 用户会话：①把分散配置抽到统一 config 模块；②仅抽取数据库/Redis/日志三类功能配置；③日志 INFO/WARN 对姓名/地址/号码/身份证脱敏，DEBUG 不变 |
| 关联任务 | 不改动既有业务契约；TASK-20261220-rdmp-dialogue 的 app 配置需兼容 |

## 目标与边界

**要解决什么：**
- 新建 `echannel-agent-config` 模块，集中管理三类功能配置：数据库参数（datasource.yml，rdmp 用）、Redis 参数（redis.yml，app 用）、日志格式（logging.yml，三服务共用），以及 logback 落盘片段（logback-common.xml）。
- app / gateway / rdmp 按需 `spring.config.import` 对应功能文件，删除服务文件里已抽取的段落。
- 日志脱敏：在 config 模块实现 `MaskingMessageConverter`（logback `%mask`），INFO/WARN/ERROR 对姓名/地址/号码/身份证脱敏；DEBUG/TRACE 原样输出不变。

**不做什么（明确排除）：**
- 不迁移整份 application.yml（上一轮"6 文件全量迁移"已被用户要求撤回，本轮不做）。
- 不抽模块专有配置（agent.* 模型通道、gateway 路由表、各 profile 变体、management 暴露项）——留在各服务自身文件。
- 不改任何业务接口、状态机、数据表、前端。
- 不做生产环境验证。
- 不把公共配置命名为根 `application.yml`，避免多个 jar 同名覆盖。

## 验收口径摘要

引用 `acceptance.feature` S1-S9。

## 验收场景评审

| 时间 | 评审人 | 评审结论 | 说明 |
|---|---|---|---|
| 2026-12-20 | Opus | 通过（9 条场景可判定，含前置/操作/可观测结果） | Terra 先写场景再实现；S7 覆盖"上轮迁移已撤回"，S8/S9 覆盖脱敏级别与端到端取证 |

## 基线 commit

基线 commit: 64a35b5（开工时 HEAD；echannel-agent-config 模块在该基线中不存在，属本任务新建）

## allowed_paths（Sol 只改这些）

```
echannel-agent-config/**/*
echannel-agent-config/src/test/java/com/nxch/agent/config/log/LogMaskerTest.java
echannel-agent-config/src/test/java/com/nxch/agent/config/log/MaskingMessageConverterTest.java
echannel-agent-app/src/main/resources/application.yml
echannel-agent-app/src/main/resources/logback-spring.xml
echannel-agent-gateway/src/main/resources/application.yml
echannel-agent-gateway/src/main/resources/logback-spring.xml
echannel-agent-rdmp/src/main/resources/application.yml
echannel-agent-rdmp/src/main/resources/logback-spring.xml
pom.xml
echannel-agent-app/pom.xml
echannel-agent-gateway/pom.xml
echannel-agent-rdmp/pom.xml
.ai-collab/contracts/path-whitelist.json
.ai-collab/gates/check_ready.py
.ai-collab/tasks/TASK-20261220-config-module/**/*
```

## 分工与授标

| 角色 | 交付输入 | 回收产物 | 状态 |
|---|---|---|---|
| Sol | 本任务卡 + api-contract.md | commit + 构建/自检摘要 | 完成（静态） |
| Terra | acceptance.feature | test-report.md | 完成（静态） |
| Luna | — | — | ~~未启用~~ |

## 决策日志（WARN / 打回 / 例外都记这里）

| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-20 | 判档 M | 新建模块 + 4 个 pom 改造 + 5 个配置改造，跨 4 模块但纯配置、无业务逻辑变更 | Opus |
| 2026-12-20 | 方案 A（Maven config 模块）而非 config/ 目录 | 用户会话明确选择；jar 自包含、classpath 部署友好 | 用户（AskUserQuestion 选 A） |
| 2026-12-20 | 4 个 pom 命中 deny，登记为例外 | 用户选 A 即授权 POM 改造；按白名单机制登记例外留痕 | 用户 + Opus |
| 2026-12-20 | 公共文件放 config/ 子路径而非 classpath 根 | 根 application.yml 会被多 jar 同名覆盖；config/ 子路径靠 import 显式引入，确定性高 | Opus |
| 2026-12-20 | 专有配置不抽（agent.*/路由/数据源/profile） | 只属于单一模块，抽取反而制造跨模块耦合 | Opus |
| 2026-12-20 | 追加：6 个 application*.yml 全部迁入 config 模块 | 用户会话要求"application 的几个文件都移动到 config 管理"；按服务分 config/{app,gateway,rdmp}/ 目录，各服务留极薄引导文件 import 目录 | 用户 + Opus |
| 2026-12-20 | 引导文件用目录 import（classpath:config/{svc}/）而非单文件 | 单文件 import 不会自动发现 application-{profile}.yml 变体；目录 import 在 Spring Boot 4 下由探针测试实测支持 profile 切换（newland/agnes） | Opus |
| 2026-12-20 | 判档更正：M→L | 追加迁移后跨 4 模块 + 新增 6 文件移动 + 2 探针测试，符合 README 的 L 档"跨模块/迁移"触发条件 | Opus |
| 2026-12-20 | WARN：23 个存量文件不在本任务 allowed_paths | 均为前序任务（rdmp-dialogue 等）既有改动，本任务未触碰，属正常存量 | Opus（确认放行） |
| 2026-12-20 | WARN：JSON 证据非图片 + commit 未回填 | roles.luna=false 无 UI 走查用 JSON 取证；commit 待用户提交后回填 | Opus（确认放行） |
| 2026-12-20 | 终审抽检 10%：目录 import 在 fat jar 实启验证 | 临时端口 18081 启动 echannel-agent.jar --spring.profiles.active=agnes，health=200、profile=agnes 生效，验证后已关闭 | Opus（抽检执行） |
| 2026-12-20 | **撤回上轮"6 文件全量迁移"** | 用户会话明确"刚才任务撤回"；6 个 application*.yml 移回各服务，删除 config/{app,gateway,rdmp}/ 与 2 个探针测试，恢复各服务完整配置 | 用户 + Opus |
| 2026-12-20 | 改为按功能分文件抽取 db/redis/log | 用户要求"仅把数据库参数、redis 参数、日志配置的功能信息抽取放到 config"；新建 datasource.yml/redis.yml/logging.yml，各服务按需 import，删除服务文件中已抽取段 | 用户 + Opus |
| 2026-12-20 | 日志脱敏用 logback MessageConverter（%mask） | 用户要求 INFO/WARN 对姓名/地址/号码/身份证脱敏、DEBUG 不变；converter 放 config 模块（三服务都依赖），按 ILoggingEvent 级别判断——DEBUG/TRACE 原样，INFO/WARN/ERROR 脱敏 | Opus |
| 2026-12-20 | 复用 core DefaultMasker 规则思路，config 模块独立实现 | gateway/rdmp 不依赖 core，converter 必须放 config；正则规则沿用身份证前3后2、手机前3后4口径，补充姓名/地址 | Opus |
| 2026-12-20 | gateway 补 logback-spring.xml 薄壳 | gateway 原无 logback 配置，logging.yml 的 %mask 需 conversionRule 注册；薄壳只保留原"控制台输出、不落盘"行为 | Opus |
| 2026-12-20 | 修 logback 弃用警告 converterClass→class | fat jar 启动日志提示 [converterClass] deprecated，两处 conversionRule 改用 class 属性 | Opus |
| 2026-12-20 | 终审抽检：脱敏端到端取证 | 独立 java 程序加载真实 logback-common.xml：INFO 输出"张**/138****5678/640*************34"，DEBUG 输出完整原文，证明脱敏与 DEBUG 不变均生效 | Opus（抽检执行） |
| 2026-12-20 | 终审抽检：运行态复验（服务重启后） | 从运行态 app fat jar 提取 BOOT-INF/lib 内 config jar，用其 logback-common.xml 复跑：INFO/WARN 四类字段全脱敏、DEBUG 原文；并确认 jar 内无 config/{app,gateway,rdmp}/ 孤儿目录 | Opus（抽检执行） |
| 2026-12-20 | 已知边界：非 Spring Boot 的 logback 无法从 jar 内解析 include | DefaultJoranConfigurator 报 "Could not find resource config/logback-common.xml"；Spring Boot 的 SpringBootJoranConfigurator 正常（运行态文件日志已用公共片段写出自定义 pattern）。仅影响自建 logback 配置的第三方场景 | Opus（记录） |
| 2026-12-20 | "没做到不允许开工"成文为 ai-collab 硬规则 | 用户原话"没做到不允许开工，这一条写到collab规则中，严格执行"；规则写入 README.md + roles/{sol,terra,opus}.md + failures/playbook.md | 用户 + Opus |
| 2026-12-20 | 新增可执行门禁 check_ready.py（开工准入） | 五项检查：契约完整/验收场景已评审留痕/allowed_paths 逐条列出/分工已授标/基线 commit 已记录；在途任务缺项判 FAIL 阻断开工，已放行任务缺项判 WARN 不追溯 | Opus |
| 2026-12-20 | 门禁豁免规则 | `.ai-collab/**` 协作产物、以及基线 commit 的 git 树中不存在的新建模块目录，允许整目录通配（`echannel-agent-config/**/*`）；既有模块目录不得用 `**` 大通配 | Opus |
| 2026-12-20 | 门禁接入 run_all.py 与看板 | run_all.py GATES 改为四道（开工准入置首）；gen_dashboard.py 同步 GATES 与横幅文案，看板红绿灯含"开工准入" | Opus |
| 2026-12-20 | 开工门禁验证 | config-module 四道全 PASS（EXIT=0）；TASK-20261212-example（待契约评审）开工准入 FAIL 被拦；看板 18 任务，example 标红、其余已放行任务 PASS/PASS/PASS/PASS | Opus（执行验证） |
| 2026-12-20 | 提交入库并回填 commit | feat(config) 9ff64fa（config 模块 + 三服务接入 + 日志脱敏，28 文件）；commit 号已回填 trace.json | Opus（执行） |
| 2026-12-22 | 手机号正则误伤面实测取证 | 扫 38 个真实日志文件：手机号模式命中 0 处、11 位纯数字串仅 1 处（UUID 片段 `9b82aa4b-ef19-...`，被连字符断开，`\b` 边界天然不误伤）。项目 ID 实际形态：需求号 `REQ-日期-序号`、traceId/taskId 为 UUID（36 位带连字符）——均不匹配裸 11 位 | Opus（执行取证） |
| 2026-12-22 | 手机号正则收窄：ID 标签排除 | 手机号与订单号/流水号/traceId 同为 11 位纯数字，仅凭数字形态无法区分，裸匹配会把「订单号 13800138000」一并打星影响排障取证。新增 ID_LABEL 规则：紧邻订单号/流水号/reqId/traceId/SKU 等标签的 11 位数字按 ID 放行；标签之外裸 11 位数字仍按手机号脱敏（宁可误伤不可漏脱敏，无标签真手机号必须盖住） | Opus |
| 2026-12-22 | 收窄后验证 | 脱敏单测 7→11 条全 PASS（新增 4 条：带标签/无标签手机号、ID 不误伤、ID 标签不掩盖后续手机号）；全量回归 125 测试 0 失败；端到端用 gateway 薄壳跑真实 logback：用户 138****5678 / 订单号与 traceId 原样保留 / SKU 原样保留 / 姓名地址身份证照常脱敏 | Opus（执行验证） |

# ADR：共享配置以独立 Maven 模块 + classpath import 方式集中管理

| 字段 | 值 |
|---|---|
| 编号 | ADR-20261220-01 |
| 状态 | 已接受 |
| 关联任务 | TASK-20261220-config-module |
| 决策人 | Opus（方案由用户选定） |

## 背景

app / gateway / rdmp 三个启动模块各自维护 application.yml 与 logback-spring.xml。其中 app 与 rdmp 的 logback-spring.xml 95% 重复（仅文件名前缀与默认端口不同），management 健康端点与 logging 基线在三个模块间散落重复。用户要求把这些配置文件抽到一个统一 config 模块，各模块引用。

约束：`.ai-collab/contracts/path-whitelist.json` 中 `**/pom.xml` 属 deny 项，需人工确认；根 application.yml 若被多个 jar 同时放在 classpath 根会发生同名覆盖。

## 决策

新建 `echannel-agent-config` 纯资源 jar，把公共配置放在 `config/` 子路径下；各启动模块用 `spring.config.import=classpath:config/common-application.yml` 引入公共基线，用 logback `<include resource="config/logback-common.xml"/>` 引入日志片段；模块专有键保留在各自 application.yml，按 Spring 配置优先级覆盖公共基线。

## 理由

1. jar 自包含：配置随依赖进 classpath，部署无需额外挂载 config/ 目录（优于 file: 方式）。
2. 确定性引入：公共文件放 `config/` 子路径，避免多个 jar 根 application.yml 同名覆盖。
3. 覆盖语义清晰：spring.config.import 导入文档的优先级**高于**声明导入的服务自身 application.yml，故导入文件不放需服务侧覆盖的键（差异化键留在服务自身文件）。
4. 消除重复：logback 落盘片段收敛为单一事实来源，新增模块只需薄壳声明端口与文件名前缀。

## 被否决的方案

| 方案 | 否决原因 |
|---|---|
| 顶层 config/ 目录 + file: 引入 | 相对工作目录脆弱、jar 不自包含、跨部署形态不一致；用户未选 |
| 公共配置命名为根 application.yml | 多 jar 同名覆盖，加载顺序不确定 |
| 抽走模块专有配置（agent.*/路由/数据源/profile） | 只属于单一模块，抽取制造无谓耦合 |

## 迁移 / 替换类任务补充

- **默认值取自旧实现何处**：management 基线取三模块共有值（include=health,info；show-details：rdmp 保留 when_authorized 覆盖）；logging.pattern.console 取 app 既有值；logback 滚动参数取 app/rdmp 既有值。
- **刻意保留的旧行为**：rdmp 的 `show-details: when_authorized`（安全口径）；app 的 `health.redis.enabled: false`；各模块专有键全部保留。
- **未迁移的能力**：无（纯配置集中，无能力删减）。

## 后果

- 正面：公共配置单一事实来源；新增模块接入成本降低；logback 重复消除。
- 负面 / 风险：运行在旧 jar 上的进程不感知新配置，必须重新构建并重启；import 路径写错会导致启动失败（用 compile 期 classpath + 启动冒烟覆盖）。
- 需要人工复核的点：4 个 pom 与 path-whitelist.json 例外（deny 项，已按用户授权登记）；重启后三服务健康检查与日志落盘文件名。

---

# ADR：撤回全量迁移，改为按功能抽取 + 日志按级别脱敏

| 字段 | 值 |
|---|---|
| 编号 | ADR-20261220-02 |
| 状态 | 已接受 |
| 关联任务 | TASK-20261220-config-module |
| 决策人 | Opus（方案由用户选定） |

## 背景

在 ADR-01 落地后，用户先要求把 6 个 application*.yml 全量迁入 config 模块（已实施），随后明确"刚才任务撤回"，改为：仅抽取数据库参数、Redis 参数、日志配置的功能信息到 config；并对日志 INFO/WARN 级别的姓名/地址/号码/身份证脱敏，DEBUG 不变。

## 决策

1. 撤回全量迁移：6 个 application*.yml 移回各服务，恢复完整配置；删除 config/{app,gateway,rdmp}/ 与 2 个探针测试。
2. 按功能分文件抽取：datasource.yml（rdmp）、redis.yml（app）、logging.yml（三服务），各服务按需 import，删除服务文件中已抽取段。
3. 日志脱敏：config 模块实现 logback `MaskingMessageConverter`（`%mask`），按 ILoggingEvent 级别判断——DEBUG/TRACE 原样，INFO/WARN/ERROR 脱敏四类字段。

## 理由

1. 全量迁移收益低：application.yml 大部分是模块专有配置，迁入 config 只改变物理位置，不减少重复，且 profile 变体依赖目录 import 的隐式行为，脆弱。
2. 按功能抽取更贴合"功能信息"诉求：db/redis/log 是真正可复用的功能配置，各服务按需引用，专有键不被污染。
3. 脱敏放 config 是唯一可行位置：gateway/rdmp 不依赖 core，converter 必须在三服务都依赖的 config 模块。
4. DEBUG 不脱敏符合"debug 不变动"：开发排查需要原文，运行期 INFO/WARN/ERROR 才脱敏。

## 被否决的方案

| 方案 | 否决原因 |
|---|---|
| 保留 6 文件全量迁移 | 用户明确要求撤回；且 profile 变体依赖目录 import 隐式行为 |
| 脱敏 converter 放 core 模块 | gateway/rdmp 不依赖 core，无法生效 |
| 用 logback TurboFilter 全局脱敏 | 无法按级别精细控制，DEBUG 也会被脱敏 |
| 脱敏规则直接用 core DefaultMasker | 缺姓名/地址规则，且返回 MaskedPayload 需适配；config 独立实现更内聚 |

## 后果

- 正面：配置按功能内聚；日志敏感字段按级别保护；DEBUG 排查不受影响。
- 负面 / 风险：正则脱敏可能误伤含手机号/身份证格式的正常文本（如订单号恰好 11 位以 1 开头）；日志改动需重启生效。
- 需要人工复核的点：脱敏规则覆盖业务真实日志格式；gateway 新增 logback 薄壳后行为（仅控制台、不落盘）符合预期。


---

## Supersede 记录（2026-12-28，变更 `consolidate-modules-and-unify-dto`）

本文件为历史决策原文，正文保留不改；以下记录本次变更对上述 ADR 的替代关系。

### 替代 ADR-20261220-01 / ADR-20261220-02 的"模块归属"部分

| 原决策 | 现状 | 说明 |
|---|---|---|
| 新建 `echannel-agent-config` 承载配置资源与日志脱敏（ADR-01） | **已失效**：`echannel-agent-config` 目录已删除，内容并入 `echannel-agent-common` | 配置资源 8 个文件按原相对路径迁入 common，`classpath:config/{logging,redis,datasource}.yml` 引用路径不变 |
| 日志脱敏 `MaskingMessageConverter` 放 config（ADR-02 决策 3） | **已失效**：迁入 `com.nxch.agent.common.log` | 2 处 logback `conversionRule` 的 class 字符串已同步改为 common 包名 |
| "脱敏 converter 放 core" 被否决（ADR-02 被否决方案） | **仍然有效**，继续否决 | 否决理由"gateway/rdmp 不依赖 core"未变：本变更后 `gateway`/`rdmp` 只依赖 `common`，不依赖 `core`；用户已明确拒绝为减少模块数而让这两个服务反向依赖 core |
| "用 logback TurboFilter 全局脱敏" 被否决 | 仍然有效 | 与本次变更无关 |
| "脱敏规则直接用 core DefaultMasker" 被否决 | 仍然有效 | 与本次变更无关 |
| ADR-02 决策 1/2：撤回全量迁移、按功能分文件抽取 datasource/redis/logging | 仍然有效 | 抽取粒度与 import 方式未变，仅承载模块由 config 换成 common |

### 为什么是 common 而不是 core

用户 2026-12-28 在探索阶段给出约束：`gateway`/`rdmp` 不得依赖 `core`，但 `core` 可以依赖 `common`。因此共享件（配置资源、脱敏、统一信封/分页、唯一 `TraceContext`）必须落在 core 之下、且无业务语义的叶子模块——即新建 `echannel-agent-common`。这一结论同时解释了为什么不能走"全吞进 core"：那会迫使 gateway/rdmp 依赖 core，与 ADR-02 的否决理由冲突。

### 连带影响

- 原 ADR-02"负面 / 风险"与"需要人工复核的点"对脱敏行为的判断继续适用（正则误伤、重启生效、gateway 控制台薄壳）。
- 新增待复核点：`app` 自身无 `logback-spring.xml`，其日志仍来自 common jar 内根级 `classpath:logback-spring.xml`；模块坐标改名后需确认 jar 内资源仍被 Spring 正确加载（待第 7 组"5 服务启动 + 日志样本核对"验证，尚未执行）。

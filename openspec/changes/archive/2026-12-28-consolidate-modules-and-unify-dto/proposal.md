# Proposal

## Why

后端 9 个模块里，`config`（4 文件 / 259 行）、`tools`（2 / 151）、`model`（22 / 1320）体量都很薄，却维持着 5 条 pom 依赖线，并让同一套东西被复制多份：统一响应体 `ApiResponse` 4 份（app / graph / rdmp / runtime 镜像）、分页 `PageResult` 2 份、链路上下文 `TraceContext` 2 份（`core.guard` 与 `rdmp.trace`，后者注释写明"与 app/core 无代码共享"）。

前后端交互类型也没有归属：app 的 8 个、rdmp 的 7 个请求/视图类型内嵌在控制器里；graph 的 `WorkflowView`、`GraphViewQuery` 躺在 `workflow` 业务包里；runtime 手抄了一份 rdmp 的 HTTP 契约镜像，且已经漂移——`RequirementView.createdAt` 在 rdmp 是 `LocalDateTime`、在 runtime 镜像里是 `String`，`LabelColor` 一边是顶层 record、一边嵌在 `RequirementDetail` 里。

约束是硬的：`gateway` 与 `rdmp` 不能依赖 `core`（ADR-20261220-02 当年正是以这一点否决了"脱敏 converter 放 core"）。所以收敛不能走"让业务服务反向依赖 core"。

## What Changes

- **新增 `echannel-agent-common`**：无业务语义的叶子模块，承载原 `config` 全部内容（`config/{datasource,redis,logging}.yml`、`logback-spring.xml`、`config/logback-common.xml`、`application-{prod,agnes,newland}.yml`、`LogMasker`、`MaskingMessageConverter`），外加平台信封 `ApiResponse`、分页 `PageResult`、唯一 `TraceContext`。`echannel-agent-config` **退役**，不与之并存。
- **`core` 吸收 `tools` 与 `model`**：`ReadConfigSnapshotTool`、`SummarizeLogTool` 归入 `com.nxch.agent.core.tool.impl`；model 的 22 个类整包归入 `com.nxch.agent.core.model`；`core` 新增对 `common` 的单向依赖。
- **`gateway` / `rdmp` 只依赖 `common`**，不依赖 `core`，保持既有边界，不推翻 ADR-20261220-02 的前提。
- **契约去重**：删除 3 份 `ApiResponse`（app / graph / rdmp）、runtime 镜像里的 `ApiResponse`、2 份 `PageResult`、`rdmp.trace.TraceContext`，统一引用 `common` 的单一实现；融合后的 `TraceContext` 保留 MDC 写入。
- **每模块新增 `dto` 包**：app 11 个、graph 5 个、rdmp 15 个、runtime 8 个前后端交互类型归位；graph 的 `WorkflowView` / `GraphViewQuery` 从 `workflow` 包移出。
- **BREAKING（构建结构）**：根 pom 的 `<modules>` 去掉 `echannel-agent-config`、`echannel-agent-tools`、`echannel-agent-model`，`dependencyManagement` 同步调整；6 个模块 pom 改依赖坐标。
- **BREAKING（配置字符串）**：`MaskingMessageConverter` 包路径变化，2 处 logback `conversionRule` 的 `class` 字符串必须同步（`common` 的 `config/logback-common.xml`、gateway 的 `logback-spring.xml`），否则 `%mask` 静默退化为字面量。
- **规约**：`dev-standards` 升版，新增"模块分层与依赖方向""前后端交互类型集中于 dto 包"两条条款，并同步既有引用模块名的条目。

**不做**：不改任何对外 HTTP 路径、请求/响应字段与错误码；不拆 `rdmp` ↔ `runtime` 的契约共享方式（本次只锁一致性，不合并类型）；不动 `echannel-agent-web` 的前端结构。

## Capabilities

### New Capabilities

- 无。本次是结构与写法约束的收敛，外部可观测行为不变，不新设行为能力。

### Modified Capabilities

- `dev-standards`: 新增两条可判定条款——模块分层固定为"`common`（无业务叶子）← `core` ← 各服务，业务服务不得依赖 `core`"，以及前后端交互类型只进 `<module>.dto`、`dto` 不依赖实体、信封与链路上下文只允许 `common` 一份实现。

## Impact

- **模块数**：9 → 7（`common`、`core`、`app`、`rdmp`、`gateway`、`graph`、`runtime`）；`core` 由 61 文件 / 2223 行增至约 89 文件 / 3953 行。
- **构建**：根 `pom.xml`（`modules`、`dependencyManagement`）＋ `core`、`app`、`rdmp`、`gateway`、`graph`、`runtime` 六个模块 pom。
- **启动装配**：`RuntimeApplication.scanBasePackages` 由 4 项（runtime / core / model / tools）收敛为 2 项（runtime / core）；`AgentApplication` 的 `com.nxch.agent` 扫描不变。
- **代码改写**：`com.nxch.agent.model` 引用 app 8 处、runtime 16 处；`com.nxch.agent.tools` 引用 runtime 1 处（扫描包声明）；DTO 挪包影响 app 9 主 + 5 测、graph 7 + 5、rdmp 8 + 1、runtime 9 + 7 个文件。
- **配置与日志**：5 个服务的 `spring.config.import: classpath:config/*.yml` 路径保持不变；`%X{traceId}` 与 `%mask` 必须在启动冒烟中逐项核对。
- **文档与治理**：`docs/ARCHITECTURE.md`（模块表与依赖图）、`docs/项目运行测试方案.md`、`.claude/skills/dev-standards/SKILL.md`（版本递增 + 变更日志）、ADR-20261220-02 的 supersede 记录、`.ai-collab/contracts/path-whitelist.json`（8 处）、`.idea/*.xml`（13 处）。
- **运行影响**：6 个服务需重新构建并重启；对外 HTTP 契约字段不变，仅内部类型位置与 `traceId` 取值来源统一。

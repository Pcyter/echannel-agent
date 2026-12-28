# Design

## Context

动机见 `proposal.md` 的 Why。设计要满足的既有约束：

- `gateway`、`rdmp` 不依赖 `core`；`P1-4` 已把"`rdmp` 保持独立"写成强制条款，`ADR-20261220-02` 以同一理由否决过"脱敏 converter 放 core"。
- 5 个服务的 `application.yml` 全部通过 `spring.config.import: classpath:config/{logging,redis,datasource}.yml` 引用共享配置，日志格式为 `%d ... [%X{traceId}] %logger{36} - %mask%n`。
- `app` 没有自己的 `logback-spring.xml`，它的日志配置来自依赖 jar 内的 `classpath:logback-spring.xml`（现由 `echannel-agent-config` 提供）。
- `core` 现无 `src/main/resources`，也无 `META-INF/spring/*.AutoConfiguration.imports`，因此被业务服务依赖时不会自动装配任何 bean；各服务扫描根分别是 `com.nxch.agent`（app）、`com.nxch.agent.runtime`（runtime）、`com.nxch.agent.gateway`、`com.nxch.agent.rdmp`、`com.nxch.agent.graph`。
- 现状盘点：`ApiResponse` 4 份、`PageResult` 2 份、`TraceContext` 2 份；交互类型 app 11 / graph 5 / rdmp 15 / runtime 8；`core` 61 文件 2223 行，`tools` 2/151，`model` 22/1320，`config` 4/259。

## Goals / Non-Goals

**Goals:**

- 模块数 9 → 7，依赖方向单向且可判定：`common` ← `core` ← 各服务，`gateway`/`rdmp` 只到 `common`。
- 信封、分页、链路上下文各只剩一份实现，且 `traceId` 仍进日志 MDC。
- 每个模块的 HTTP 交互类型有唯一归属目录，且不再依赖实体。
- 既有历史决策（ADR-20261220-02）被显式 supersede，而不是被悄悄推翻。

**Non-Goals:**

- 不改任何对外 HTTP 路径、字段名、必填性与错误码。
- 不合并 `rdmp` 与 `runtime` 的契约类型（只对齐字段并加一致性测试）。
- 不拆 `echannel-agent-web` 的前端结构与 `types.ts`。
- 不引入新框架、不新增 `common` 之外的共享模块。

## Decisions

### D1 用"叶子 common + 核心 core"替代"config 并入 core"

新增 `echannel-agent-common`（`com.nxch.agent.common.*`），`echannel-agent-config` 退役并入其中，`tools`、`model` 并入 `core`。`common` 不依赖任何本项目模块；`core` 依赖 `common`；`gateway`、`rdmp` 只依赖 `common`。

备选与否决理由：

| 方案 | 否决理由 |
|---|---|
| config 并入 core，gateway/rdmp 改为依赖 core | 用户明确"不能"；与 `P1-4` 与 ADR-20261220-02 冲突，且把 Agent 底座塞进纯 CRUD 服务的类路径 |
| 保留 config，另建 common | 两个共享模块并列，模块数不降（9→8→实际 9），共享件归属立刻产生二义 |
| 把共享件放进 gateway 再让别人依赖它 | 网关变成共享库，端口与部署耦合，风险更高 |

### D2 common 的资源目录保持 `config/` 不变

原 `echannel-agent-config/src/main/resources` 下的 `config/{datasource,redis,logging}.yml`、`config/logback-common.xml`、根级 `logback-spring.xml`、`application-{prod,agnes,newland}.yml` **整体平移到 `echannel-agent-common/src/main/resources` 的相同相对路径**。

理由：5 个服务的 `spring.config.import` 与 logback 的 `<include resource="config/logback-common.xml"/>` 都是路径常量，路径不变则这 7 处引用零改动；`app` 依赖 jar 内根级 `logback-spring.xml` 生效的链路也保持不变。

### D3 core 的包路径与新增依赖

- `com.nxch.agent.tools.ReadConfigSnapshotTool` / `SummarizeLogTool` → `com.nxch.agent.core.tool.impl.*`
- `com.nxch.agent.model.*`（22 类）→ `com.nxch.agent.core.model.*`（整包平移，类名不变）
- `core/pom.xml`：新增 `echannel-agent-common`、`org.springframework:spring-web`（原 model 需要）、保留 `jackson-databind`；`spring-boot-starter` 已有。

包名变化只影响引用点，不改类内部逻辑：`app` 8 处、`runtime` 16 处 `com.nxch.agent.model` 引用，`runtime` 1 处 `com.nxch.agent.tools`（`scanBasePackages` 声明，直接删除该项）。

### D4 TraceContext 取两者并集：保留 core 的 API 形态 + rdmp 的 MDC 写入

唯一实现落 `com.nxch.agent.common.trace.TraceContext`，签名取 core 版为主体（`set(traceId, taskId, userId)`、`traceId()/taskId()/userId()` 返回 `Optional`、`traceIdOr/taskIdOr/userIdOr`、`clear()`），并在 `set`/`clear` 内补 `MDC.put("traceId")` / `MDC.remove("traceId")`。

`rdmp` 侧只改两处：`TraceIdFilter` 调 `set(traceId, null, userId)`（原来两参），`ApiResponse` 改 import。`rdmp.trace.TraceContext` 整文件删除。

备选：保留 core 版"不碰 MDC" → 否决，5 个服务的 `[%X{traceId}]` 会全变空白，且不报错。

### D5 ApiResponse 取三份实现的并集，而不是任选一份

`common` 版保留全部在用形态：`ok(T)`、`ok(T, String traceIdOverride)`（graph 的请求头优先语义）、`ok()`（rdmp 无数据变体）、`fail(int, String)`、`fail(int, String, String)`。`traceId` 缺省仍回落 `TraceContext.traceIdOr("-")`。

理由：合并的目的是消除副本，不是丢能力；保留重载可让 app/rdmp 的调用点零改动，graph 只需改 import。`PageResult` 用 `rdmp` 版（`total/page/size/records`），`runtime` 镜像改引用。

### D6 dto 包采用"每模块一个平铺 dto 包 + 按域聚合文件"

`<module>.dto` 平铺，按域聚合，沿用仓内既有 `RequirementDtos` 风格：

```text
app/dto      ChatDtos(或保留 ChatRequest/ChatResponse 独立文件) / ConversationDtos / ApprovalDtos
graph/dto    WorkflowDtos（WorkflowView、GraphViewQuery、SubmitRequest、DecisionRequest）
rdmp/dto     RequirementDtos / DictDtos / CommentDtos / HistoryDtos
runtime/dto  RdmpDtos（镜像，字段对齐 rdmp）
```

不按接口再分子包（如 `dto/requirement`），因为单模块最多 15 个类型，二级目录只增加跳转成本。`app` 已有的 `ChatRequest`/`ChatResponse` 独立文件保留，避免无收益的大 diff。

**实施偏离（2026-12-28 记录）**：`GraphViewQuery` 未移入 `graph/dto`，保留为 `graph/workflow` 包内的 `@Component`（只把它的两个内嵌 record 迁入 `WorkflowDtos`）。原因是该类本身是查询装配组件（读检查点、拼视图），不是交互类型；整体搬进 `dto` 会让 `dto` 包依赖检查点存储，与 D7"dto 只留字段与校验"的口径相反。`app/dto` 落地为 `ChatRequest`/`ChatResponse`/`ConversationDtos`/`AdminDtos`（design 里暂名 `ApprovalDtos` 的那组实际是 `AdminController` 的管理类视图）。`rdmp/dto` 的实体装配点最终落在 `rdmp/service/ViewMapper`（D7 允许的 `RequirementAssembler` 形态之一），承载 requirement/comment/dictType/dictItem/history 五类转换。

### D7 视图工厂迁出 dto

`RequirementDtos.RequirementView.from(ReqRequirement)` 是 dto 内唯一的实体耦合点（调用点仅 `rdmp/controller/RequirementController.java`）。改为在 `rdmp/service` 下新增装配方法（`RequirementAssembler` 或 `RequirementService` 的静态方法），`dto` 只留字段与校验注解。`runtime` 镜像的 `createdAt/updatedAt` 由 `String` 改为 `LocalDateTime`，与 `rdmp` 对齐（runtime 是 `spring-boot-starter-web` 应用，`jackson-datatype-jsr310` 已随依赖引入）。

### D8 迁移按可回滚批次推进，每批以启动冒烟为验收

```text
B0 基线   跑 scripts/e2e-smoke.ps1；抓一份含 [traceId] 与 %mask 的日志样本；mvn -q clean test 全绿
B1 common 新建模块 + config 内容平移 + 6 个 pom 改坐标 + 2 处 conversionRule 同步
         验收：5 服务启动成功，日志格式与 B0 逐字一致，%mask 仍脱敏，[traceId] 非空
B2 core   吸收 tools/model，改 import 与 scanBasePackages，core 增加 common 依赖
         验收：全模块 test 全绿；runtime/app 启动正常
B3 契约   TraceContext / ApiResponse / PageResult 收敛进 common，删 4 份副本
         验收：rdmp 用同一 filter 后响应 traceId 不为 "-"，日志 [traceId] 仍非空
B4 dto    各模块 dto 包落地，graph 两个视图类出包，dto 与实体解耦
         验收：接口回归（前端 4 个 api 文件对应端点冒烟）
B5 治理   规约条文与版本、ARCHITECTURE.md、运行测试方案、ADR supersede、path-whitelist、.idea
```

回滚策略：按批次 `git revert`；B1 之前不改任何 Java 逻辑，B2 之前不改任何配置字符串，保证前两批失败时不影响运行行为。

## Risks / Trade-offs

- [日志 `[traceId]` 变空白] D4 融合时若只保留 core 的 ThreadLocal 行为 → 缓解：`set()` 内强制 `MDC.put`，加单测断言 MDC 值，并在 B1/B3 冒烟里 grep 日志行。
- [`%mask` 静默失效] `conversionRule class` 是字符串，包名改了不报错 → 缓解：B1 同批改 `common/config/logback-common.xml` 与 `gateway/logback-spring.xml` 两处；冒烟时打一条含手机号的 INFO 日志，确认被脱敏。
- [app 日志配置丢失] `app` 依赖 jar 内根级 `logback-spring.xml` 生效，若平移时错位到子目录则 app 静默退回 Boot 默认格式 → 缓解：B1 验收比对日志格式，必要时补一条启动检查项。
- [`core` 不再是"纯契约层"] 带上了 model 实现与 `spring-web` → 权衡：接受，同步改 `ARCHITECTURE.md` 与 `P1-2` 的表述边界（"零业务"仍成立，但不再是"纯契约"）。
- [`rdmp` 响应 `traceId` 变成 "-"] `TraceIdFilter` 仍写旧类型 → 缓解：B3 同批改 filter 并加"响应体 traceId 非 '-'"断言。
- [`common` 变成垃圾桶] → 缓解：`dev-standards` 新增准入条款（见增量规格），评审按条款判阻断。
- [构建顺序] `common` 必须先于 `core` → 缓解：根 pom `modules` 顺序调整为 `common`、`core`、其余。
- [契约镜像继续漂移] → 缓解：B4 增加 `runtime` 侧契约测试，用 `rdmp` 产出的 JSON 样本断言字段与 `LocalDateTime` 解析。
- [人工确认范围] `pom.xml` 改动属 `P6-3` 红线 → 缓解：pom 改动集中在一批提交，单独提请确认。

## Open Questions

- `echannel-agent-web/src/types.ts` 是否按后端模块拆成多文件（本次不做，仅记录）。
- `common` 是否顺带承载后续出现的时间/ID 工具类（按准入条款逐案判定，不预先建空包）。

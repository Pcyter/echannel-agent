# CR 演练与条款出处抽查

用于验证规约"可判定、可引用、有出处"。对象：`echannel-agent-rdmp/.../service/RequirementService.java`（294 行，2026-12-26 版本）。结论按规约要求三段输出。

## 一、评审结论（RequirementService）

### 阻断项（违反【强制】）

无。

### 建议项（违反【推荐】/【参考】）

1. `RequirementService.java:96` — 违反 A6-3（`log.error` 必须把异常对象作为最后一个参数）。
   现状：`log.error("requirement.create 编号生成冲突重试耗尽 title={} operator={}", title, operator())`，紧接着 `throw new IllegalStateException(..., last)`；日志里没有 `last`（`DuplicateKeyException`），排障时看不到"冲突在哪一列/哪张唯一键"。
   修复：`log.error("requirement.create 编号生成冲突重试耗尽 title={} operator={}", title, operator(), last);`
2. `RequirementService.java:62-63、151-152` — 违反 A1-2（禁魔法值）。
   现状：`"FEATURE"`、`"P2"`、`"REQ_TYPE"`、`"REQ_PRIORITY"` 以字面量出现，同一字典类型在 create 与 update 两处各写一遍，改字典编码时容易漏改。
   修复：提为 `private static final String DEFAULT_TYPE = "FEATURE"` 之类的常量，或建 `DictTypes` 常量类集中放置。
3. `RequirementService.java:216` — 违反 A4-3（时间统一 `java.time`）的计时口径。
   现状：`long start = System.currentTimeMillis();`，用于计算流转耗时；系统时钟回拨/校时会产生负值。
   修复：改 `System.nanoTime()`（单调时钟），差值再换算毫秒。

### 项目约定项（`P` 段偏离）

1. `RequirementService.java:134` 注释（"乐观锁（version 注解自动 WHERE version=?，0 行 1005）"） — 与实现不符，属 P5-4 口径风险。
   现状：第 145 行是先比较 `version` 再抛 1005，并没有走到"0 行更新"分支；`create`（第 55 行）与 `update`（第 135 行）都有 `@Transactional`，事务边界没问题，但两处版本语义不同会让后来者误以为无需前置比较。
   修复：注释改为"前置版本比对（1005）+ 注解级版本兜底"，或在 `rows == 0` 分支（第 180 行附近）也补 1005。
2. `GlobalExceptionHandler.java:49` — 违反 P4-3（失败信息禁暴露异常类名）。
   现状：`.body(ApiResponse.fail(500, "服务内部错误: " + e.getClass().getSimpleName()))`，把内部异常类型返回给前端。
   修复：响应固定为"服务内部错误"，异常类名与堆栈只进 `log.error`。

## 二、条款出处抽查（10 条，按规约要求逐条落到文件）

| 条款 | 出处 | 结论 |
| --- | --- | --- |
| A4-1 禁池化工厂方法 | 主代码仅 1 处 `Executors.newSingleThreadScheduledExecutor`：`app/controller/ChatStreamController.java:43`，自带命名守护线程工厂，属条款允许的单线程定时器 | 条款按此收窄，未误伤 |
| A4-2 `ThreadLocal` 必须清理 | `core/guard/TraceContext.java:36-39`、`rdmp/trace/TraceContext.java:37-39` 提供 `clear()` 并逐个 `remove()` | 正例成立 |
| A4-3 统一 `java.time` | 主代码 `SimpleDateFormat` 0 处；`RequirementService` 用 `LocalDate`/`ZoneId` | 成立，仅计时口径需改 |
| A4-4 虚拟线程假设 | `app/application.yml:15-17`、`runtime`、`graph` 均 `spring.threads.virtual.enabled: true` | 成立 |
| A6-2 业务异常统一 | `rdmp/service/BizException` + `rdmp/controller/GlobalExceptionHandler.java:28-31` | 成立 |
| A6-5 禁 `System.out` | 主代码 `System.out.print` 0 处、`printStackTrace` 0 处 | 成立 |
| P1-1 依赖方向 | `app/pom.xml` 依赖 core/model/tools/runtime；`core/pom.xml` 无模块依赖 | 成立 |
| P1-2 `core` 零业务 | `core/pom.xml` 仅 `spring-boot-starter`、`configuration-processor`、`jackson-databind`、测试 | 成立 |
| P2-1 守门唯一出口 | `model/ModelGatewayConfig.java:16-20`：`@Primary` 装配 `GuardedModelGateway(rawModelGateway, gatekeeper, auditLogger)` | 成立 |
| P2-4 通道必须设超时 | 反例：`DashScopeRawModelGateway.java:34`、`OllamaRawModelGateway.java:31` 裸 `RestClient.builder().baseUrl(...).build()`；`NewlandRawModelGateway.java:54` 已带 `requestFactory` | 条款成立，存量待修（`ARCHITECTURE.md` §4 问题 3） |

## 三、演练得出的规约修订

- A4-1 原写"禁 `Executors.new*` 工厂方法"，会误伤 `ChatStreamController` 合法的单线程定时器（命名守护线程）。按"以代码事实为准"改为只禁池化工厂方法，并标注允许的单线程定时器形态。
- P5-4 原写乐观锁冲突码为 1008，实测 `RequirementService.update:148` 与 `GlobalExceptionHandler` 均用 1005；已改为 1005 并以文件位置为出处。
- 演练记录属于变更过程材料，不做长期维护；条款本身已按上两条修订，版本仍为 v1.0.0（首版未发布前的口径修正）。

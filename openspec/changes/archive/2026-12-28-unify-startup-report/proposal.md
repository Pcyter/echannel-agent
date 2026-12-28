# Proposal

## Why

五个 Spring Boot 入口（gateway :8080、app :8081、runtime :8082、rdmp :8084、graph :8085）目前只有 `app` 有 `StartupInfoPrinter`：启动成功后打印 banner 与端口。其余四个服务启动成功后没有「我是谁、实际占哪个端口、跑的是哪个 profile」的统一输出，运维只能从框架的 `Tomcat started on port` 行、或直接按 `application.yml` 反推；`--server.port` 覆盖、端口冲突漂移时，日志里看到的端口与实际绑定值可能不是一回事。

多进程本地演示时这个问题最明显：五个进程的启动日志长得几乎一样，无法一眼区分谁起来了、谁没起来。已存在的 `StartupInfoPrinter` 又落在 `app` 模块（`com.nxch.agent.app.config`），无法被 `gateway`、`rdmp` 复用——它们的依赖边界只到 `common`。

## What Changes

- **新增 `common` 启动报告（唯一实现）**：`com.nxch.agent.common.startup` 承载启动结果输出；以 Spring Boot 自动配置注册（`META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`），五个服务**零代码改动**即可获得同一条启动报告，符合 dev-standards「被两个及以上服务共用的横切件放 `common`」。
- **统一输出内容与口径**：一个 banner 块，加一行固定字段的启动报告 `service.started name=<服务名> port=<实际端口> profiles=<生效 profile> costMs=<启动耗时>`；级别 `INFO`。端口取运行中的 `WebServer` 实际绑定值（`--server.port` 覆盖、随机端口 `0` 都准确），服务名取 `spring.application.name`（缺失时回退主类简单名），profile 取 `Environment.getActiveProfiles()`，耗时取 `ApplicationReadyEvent.getTimeTaken()`。
- **删除 `app` 的 `StartupInfoPrinter`**：功能由 `common` 取代，避免 `app` 出现两条启动报告（`app` 的组件扫描覆盖 `com.nxch.agent`，会把 `common` 的类一并扫到，所以新实现不挂 `@Component`，只由自动配置产出 bean）。
- **新增开关 `agent.startup.report.enabled`**（默认 `true`）：需要纯 Boot 原始输出时可按服务关闭，不必改代码。
- **`common` pom 增加编译期依赖**：`spring-boot`、`spring-boot-autoconfigure`、`lombok` 均 `provided`，不向使用方传导；`common` 仍然不依赖任何 `com.nxch:echannel-agent-*` 坐标，模块分层不变。

**不做**：不改 Spring Boot 自带 banner（`spring.main.banner-mode` 保持默认），不接管启动失败（`ApplicationFailedEvent` 仍由 Boot 输出），不改任何服务端口、健康检查与对外 HTTP 契约，不打印配置明细、密钥或环境变量。

## Capabilities

### New Capabilities

- 无。启动报告是既有「运维可观测」能力的补充，不新设能力边界。

### Modified Capabilities

- `ops-observability`: 新增「启动结果统一输出」要求——每个服务启动成功后由 `common` 的同一实现输出一条固定字段的启动报告，字段缺失时的回退值与「不得各服务自建副本」的约束一并固定。

## Impact

- **代码**：`common` 新增 `com.nxch.agent.common.startup`（报告值对象/格式化、事件监听、自动配置、属性）与自动配置清单；`app` 删除 `StartupInfoPrinter` 一个类；`gateway`、`rdmp`、`graph`、`runtime` 无代码改动。
- **构建**：`echannel-agent-common/pom.xml` 新增 3 个 `provided` 依赖；根 `pom.xml` 不改。
- **运行日志**：五个服务启动成功后各多出一个固定 banner 块与一行 `service.started`，可按该事件名检索；启动耗时、profile 随之可见。
- **测试**：`common` 增加单测（字段格式化、缺失回退、端口未知分支）；五个服务需逐一启动冒烟核对输出一致。
- **文档**：`README.md` 启动章节补充「启动完成看 `service.started` 一行」的说明；`docs/ARCHITECTURE.md` 的 `common` 职责清单补一项。

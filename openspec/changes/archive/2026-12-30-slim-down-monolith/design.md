# Design

## Context

`convert-to-modular-monolith`（已归档）将项目收敛为单进程单可执行包，保留 `echannel-agent-gateway` 模块与 4 个独立启动类作为「回退形态」。本次变更为形态收敛：删除多进程残留，只保留库形态服务模块 + 唯一可执行包。现状关键约束：

- `app.monolith.MonolithEntryFilter` 依赖 gateway 模块的 `GatewayProps`（限流配置属性）与 `RateLimitFilter.TokenBucket`（令牌桶实现）。
- 各模块 `src/main/resources/config/<module>.yml` 与 `application.yml` 根配置在单体中由 `echannel-agent-app/application.yml` 的 `spring.config.import` 合并；独立启动类依赖各自的根配置。
- 模块依赖方向约束（既有）：`common -> core -> 服务`；`rdmp` 不依赖 `core`/`app`；`app` 是唯一聚合根。

## Goals / Non-Goals

**Goals**

- 删除 `echannel-agent-gateway` 模块与 4 个独立启动类、`*-exec.jar` 打包配置。
- 删除 `agent.monolith.inprocess` HTTP 回退链路与 `MonolithHttpFallbackConfig`。
- 限流配置属性与令牌桶能力下沉至 `app.monolith` 包，行为与日志字段不变。
- 合并各模块 `config/<module>.yml` 静态键到 app 根配置（能合并的模块 `config` 目录整体移除），日志配置保持 common 统一。
- 同步更新 `README.md`、`docs/ARCHITECTURE.md`、根 `spec.md`、`scripts/demo-up.*`。

**Non-Goals**

- 不改变旧前缀入口、限流阈值默认值、AgentCard 地址生成规则等外部可观察行为。
- 不动 `common`/`core`/`runtime`/`graph`/`rdmp` 的业务实现与包结构（仅移除启动类与独立配置）。
- 不引入新的依赖或数据库迁移。
- 不改变前端与 Vite 代理目标。

## Decisions

**D1：gateway 能力下沉位置 = `app.monolith` 包（非新建模块、非并入 common）**

- 令牌桶（`TokenBucket`）是纯算法类，`GatewayProps`（`gateway.rate-limit.*` 属性绑定）是 `@ConfigurationProperties`。两者无 Spring Cloud Gateway 依赖，可直接复制为 `app.monolith` 包内类（保持 `gateway.rate-limit.*` 配置键名不变，避免改 app 根配置）。
- 备选：并入 `common`。否决——common 是零依赖底座，不应承载 app 专属入口限流的绑定属性；且 rdmp 依赖 common，会把限流配置传播到需求平台，违背「跨模块解耦」。
- `GatewayCorsConfig` 删除（单体入口由 `MonolithEntryFilter` + 既有 CORS 处理，且 `agent.gateway.standalone=false` 时本就不装配）。
- `GatewayRouteResolver` 及其测试删除（`MonolithEntryFilter` 自带 `resolve()` 静态方法，未使用该类）。

**D2：启动类与独立配置删除范围**

- 删除 `GatewayApplication`、`RuntimeApplication`、`GraphApplication`、`RdmpApplication` 及 `@SpringBootApplication` 注解相关。
- 各模块 `src/main/resources/application.yml`（独立启动根配置）与 `logback-spring.xml` 删除，日志统一走 common 的 `config/logging.yml`。
- 各模块 pom 移除 `<classifier>exec</classifier>` 与 `spring-boot-maven-plugin` 的 repackage/exec 配置，回归普通 jar。
- `AgentApplication` 组件扫描中的 `exclude` 清单（排除 4 个 `*Application`）整体移除。
- 备选：保留启动类但标注 deprecated。否决——保留即保留多进程形态认知成本，与本次目的冲突。

**D3：回退链路删除**

- 删除 `MonolithHttpFallbackConfig` 与 `agent.monolith.inprocess` 键（固定进程内）；`InProcess*` 四个组件改为无条件装配。
- `agent.a2a.delegate-enabled`（委托本地只读查询 vs 独立 A2A 调用）保留——这是分析委托的模式开关，不依赖独立进程在运行，属行为配置而非形态回退。
- `agent.runtime.standalone`/`agent.graph.standalone`/`agent.gateway.standalone` 三键及对应条件装配（如 `TraceIdFilter`/`CorsFilter` 的 standalone 判定）删除，相关过滤器在单体下固定关闭或固定开启的装配简化。

**D4：配置合并策略**

- 各模块 `config/<module>.yml`：将纯静态键（限流阈值默认、检查点目录默认、jackson/mybatis-flex 等）合并进 `echannel-agent-app/src/main/resources/application.yml`；保留 profile 差异键在 `common/application-*.yml`。
- 合并后 `spring.config.import` 清单相应精简；app 根配置成为唯一根配置，common 持日志与脱敏 profile。
- 验证口径：`local`/`newland` 启动解析结果与合并前一致（provider、数据源、端口、限流、检查点目录）。

**D5：文档同步**

- `README.md`：模块结构表去掉「独立回退 :808x」列项与 `*-exec.jar` 描述；「启动」章节改为仅单可执行包；「内网演示」删除独立启动回退说明；版本说明 `monolith v1.0` 条目追加「slim v1.1：移除独立启动与独立网关模块」一行（或新增 `slim v1.1` 小节，按既有格式）。
- `docs/ARCHITECTURE.md` 与根 `spec.md`：拓扑图、模块表、端口表更新为单进程口径；删除「五进程/多端口」现行结论（历史记录不回改）。
- `scripts/demo-up.*`：删除独立启动相关参数分支与提示；保留 `-WithWeb`、`-Agui`、`-Profile`、`-SkipBuild`、`-Stop`。

## Risks / Trade-offs

- [删除回退路径后无法单独起某个服务排障] → 可接受；排障可用 `--debug` 启动完整单体 jar + Arthas。若未来需要多进程形态，从归档 change 的 diff 重新引入。
- [`GatewayProps`/`TokenBucket` 复制后双份代码漂移] → 单一持有方变为 `app.monolith`，原 gateway 模块随删除不复存在，无漂移面。
- [配置合并后某 profile 行为回归] → 以 `local`/`newland` 启动解析结果对照为验收（D4 验证口径），回归测试保留 `MonolithContextIntegrationTest`。
- [删除 `logback-spring.xml` 后日志格式变化] → common 的 `config/logging.yml` 已统一 pattern；验证启动日志方框与脱敏行为不变。

## Migration Plan

1. 实现（tasks 顺序）：先下沉限流类与配置键 → 删 gateway 模块与依赖 → 删启动类/独立配置/exec 打包 → 删回退链路 → 合并配置与文档 → 全量测试与实机验证。
2. 回滚策略：本 change 未归档前可整体 revert；归档后以 git 历史回退（删除操作为主，revert 即可恢复）。

## Open Questions

- 无（所有影响行为的问题已在 proposal 阶段确认：激进范围、删除回退、gateway 能力下沉位置）。

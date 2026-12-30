# Proposal

## Why

`convert-to-modular-monolith` 已把项目收敛为单进程单可执行包（8080），但仓库仍保留大量多进程形态的残留：`echannel-agent-gateway` 独立模块（单体形态下其路由/限流能力已由 `app.monolith.MonolithEntryFilter` 等价实现）、4 个独立启动类与 `*-exec.jar` 可执行包、`agent.monolith.inprocess=false` HTTP 回退链路、各模块独立的 `config/<module>.yml` 与 `logback-spring.xml`、以及 README/docs 中关于"独立启动回退"的大量描述。这些残留增加了维护面与认知成本，且已无使用场景（默认演示与 Docker 均为单进程）。

## What Changes

- **BREAKING**：删除 `echannel-agent-gateway` 模块（Maven 子模块、`pom.xml` 中 module 与 dependencyManagement 条目、`echannel-agent-app` 对它的依赖与 exclusions）。`MonolithEntryFilter` 对 `GatewayProps`/`TokenBucket` 的引用改在 `app.monolith` 内自建等价实现（令牌桶与限流配置属性下沉到 app）。
- **BREAKING**：删除 4 个独立启动类 `GatewayApplication`（随模块删除）、`RuntimeApplication`、`GraphApplication`、`RdmpApplication`，及其配套的独立 `application.yml` 根配置、`logback-spring.xml`、`*-exec.jar` 打包配置（`<classifier>exec</classifier>`）与 `finalName`；各模块回归纯库形态（jar），仅由 `echannel-agent-app` 组装启动。
- **BREAKING**：删除 `MonolithHttpFallbackConfig` 与 `agent.monolith.inprocess` 开关（固定为进程内调用）；保留 `InProcess*` 四个进程内适配组件。`agent.a2a.delegate-enabled` 回退本地只读查询的开关保留（不依赖独立进程）。
- 删除 `application.yml` 中 `agent.runtime.standalone`、`agent.graph.standalone`、`agent.gateway.standalone` 开关与对应条件装配代码。
- 合并配置包：各模块 `src/main/resources/config/<module>.yml` 中无 profile 依赖的静态键合并进 `echannel-agent-app/src/main/resources/application.yml`（保持 `spring.config.import` 仅保留确有必要的模块专属文件；能合并的模块 `config` 目录整体移除），各模块独立的 `application-*.yml`（若存在）与 `logback-spring.xml` 收敛到 `echannel-agent-common` 统一持有。
- 精简文档：`README.md` 删除「独立启动回退」「`*-exec.jar`」「多进程演示」相关章节与版本说明中的回退描述；`docs/ARCHITECTURE.md` 与根 `spec.md` 同步更新拓扑与模块表；脚本 `demo-up.*` 删除多进程/独立启动相关参数分支。

## Capabilities

### New Capabilities

- `slim-monolith-runtime`: 精简后单体的运行契约 —— 唯一可执行包、无独立启动类、无 HTTP 回退链路、进程内调用为唯一跨模块调用方式，旧前缀入口与限流语义保持 `monolith-runtime` / `gateway-rate-limit` 既有行为。

### Modified Capabilities

（无。限流与路由语义由保留在 `app.monolith` 的过滤链继续满足，行为不变；本变更是形态收敛，不改变外部可观察的请求/响应行为，除删除多进程回退路径本身。）

## Impact

- 删除：`echannel-agent-gateway/`（整目录）、`RuntimeApplication`/`GraphApplication`/`RdmpApplication` 及 4 个 `pom.xml` 中 exec 打包配置、`MonolithHttpFallbackConfig`、`GatewayCorsConfig`/`GatewayRouteResolver` 等 gateway 独有类（`GatewayProps`/`TokenBucket` 能力下沉到 app）。
- 移动：`GatewayProps` 限流配置 → `app.monolith` 包；各模块 `config/*.yml` 静态键 → app 根配置。
- 更新：根 `pom.xml`（module 列表、dependencyManagement）、`echannel-agent-app/pom.xml`（去 gateway 依赖与 exclusions）、`app/application.yml`（去 standalone 开关、合并 import 清单）、`README.md`、`docs/ARCHITECTURE.md`、`spec.md`、`scripts/demo-up.*`。
- 测试：删除 gateway 模块测试与 HTTP 回退相关测试（`MonolithHttpFallbackContextTest`），保留并调整 `MonolithEntryFilterTest`（限流类下沉后改包）。
- 风险：删除独立启动回退后，无法再单独起某个服务排障；若未来需要多进程形态须重新引入。属可接受取舍（默认演示与 Docker 均为单进程）。

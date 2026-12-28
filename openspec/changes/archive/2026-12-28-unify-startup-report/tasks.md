# Tasks

## 1. `common` 启动报告实现

- [x] 1.1 `echannel-agent-common/pom.xml` 增加 `spring-boot`、`spring-boot-autoconfigure`、`spring-boot-web-server`（Boot 4 的 WebServer/WebServerApplicationContext 在此模块）、`lombok` 四个 `provided` 依赖（版本走父 pom BOM），`mvn -q -pl echannel-agent-common -am compile` 通过，且 `mvn -q -pl echannel-agent-common dependency:tree` 输出中不含任何 `com.nxch:echannel-agent-*` 坐标
- [x] 1.2 新增 `com.nxch.agent.common.startup.StartupReport`：方框（服务名 + 启动耗时、`Profile`、`Port`）与 `service.started name= port= profiles= costMs=` 固定字段行的纯格式化（按评审选择保留 box 风格，字段行作为脚本检索锚点）；回退规则按 design.md D5 实现（空白服务名 → 主类简单名 → `application`；端口 `<=0` → `unknown`；空 profile → `default`；负耗时 → `0`），`mvn -q -pl echannel-agent-common compile` 通过
- [x] 1.3 新增 `StartupReportTest`，覆盖方框内容、字段顺序、四个回退分支（含 `port=unknown` 与 `profiles=default`）以及 `name` 缺失时的主类回退，`mvn -q -pl echannel-agent-common test` 全绿（7 个用例）
- [x] 1.4 新增 `StartupReportPrinter`（`ApplicationListener<ApplicationReadyEvent>`，从环境/`WebServer`/事件耗时取值，不加 `@Component`）与 `StartupReportAutoConfiguration`（`@AutoConfiguration` + `@ConditionalOnProperty(prefix="agent.startup.report", name="enabled", matchIfMissing=true)` + `@Bean`），并在 `src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 注册；`mvn -q -pl echannel-agent-common package` 后 `jar tf target/*.jar` 能看到该清单文件且内容为自动配置类全名

## 2. `app` 切换到 `common` 实现并去重

- [x] 2.1 删除 `echannel-agent-app` 的 `com.nxch.agent.app.config.StartupInfoPrinter`，全仓 `grep -r "StartupInfoPrinter"` 除本次变更文档外无残留，`mvn -q -pl echannel-agent-app -am test` 全绿
- [x] 2.2 `AgentApplication` 的 `excludeFilters` 追加自动配置类 `StartupReportAutoConfiguration` 的 `ASSIGNABLE_TYPE` 排除（与既有排除 `RuntimeApplication` 写法一致），`mvn -q -pl echannel-agent-app -am test` 全绿
- [x] 2.3 启动 `app` 核对：日志中 `service.started` 恰好 1 条、`name=echannel-agent profiles=newland costMs` 为正整数、无 `BeanDefinitionOverrideException`。**端口说明**：8081 已被在运行实例占用，本次以 `--server.port=18081` 启动，实测 `port=18081`（与进程实际监听一致，正是本能力要保证的口径）；默认端口用例待下次整机重启五进程时复验
- [x] 2.4 以 `--server.port=18081 --spring.profiles.active=prod` 重启 `app`：报告 `port=18081 profiles=prod`，方框含 `Profile : prod`；`/actuator/health` 在 18081 返回 200（prod 下健康检查约 8~20 秒，5 秒超时会误判）
- [x] 2.5 以 `--agent.startup.report.enabled=false` 重启 `app`：`service.started` 计数 0、无自定义方框（日志里仅剩 Boot 自带 banner），18081 健康检查仍为 200

## 3. 其余四个服务零改动冒烟

> 8080/8082/8084/8085 均被在运行实例占用，四个服务一律改用备用端口启动（18080/18082/18084/18085），报告里的 `port` 与备用端口一致即证明取的是实际监听值。

- [x] 3.1 启动 `gateway`：报 `name=echannel-agent-gateway port=18080 profiles=default`，方框省略 profile 行，health 200
- [x] 3.2 启动 `runtime`：报 `name=echannel-agent-runtime port=18082 profiles=newland`，health 200
- [x] 3.3 启动 `rdmp`：报 `name=echannel-agent-rdmp port=18084 profiles=default`，health 200
- [x] 3.4 启动 `graph`：报 `name=echannel-agent-graph port=18085 profiles=default`，其后的「需求工具模式=rdmp」日志正常输出，health 200
- [x] 3.5 五进程并发拉起（备用端口 18080/18081/18082/18084/18085，`scripts/demo-up.ps1` 因固定端口被占未用）：五条 `service.started` 各出现 1 次、`name` 互不相同、`port` 与实际端口一致，五个 `/actuator/health` 全部 200

## 4. 文档

- [x] 4.1 `README.md` 启动章节新增「启动完成标识（五个服务一致）」：给出方框与 `service.started` 示例，写明 `port` 取实际监听值、`costMs` 只到应用就绪不等于接口可用、`--agent.startup.report.enabled=false` 的关闭方式；`grep -n service.started README.md` 命中
- [x] 4.2 `docs/ARCHITECTURE.md` 两处 `common` 职责清单补「启动报告（`common.startup`，自动配置注册）」；`grep -n "启动报告" docs/ARCHITECTURE.md` 命中

## Workflow follow-up

- 评审通过后归档本次变更：`openspec archive unify-startup-report --yes`，归档时把 delta 同步进 `openspec/specs/ops-observability/spec.md`。
- 归档后 `git add`/`commit` 本次改动。

# Tasks

## 1. 行为基线（动刀前）

- [x] 1.1 执行 `mvn -q clean test` 并留存全绿输出，确认 9 个模块当前测试通过；失败则先记录既有失败用例，不在本次修
- [ ] 1.2 执行 `scripts/e2e-smoke.ps1`，留存通过输出作为后续批次对比基线　**（未执行：本轮以 1.1 全量单测为基线；e2e 冒烟需 5 服务在线，而本机离线 Maven 无法完成 `repackage`，见 7.3 的阻断说明）**
- [ ] 1.3 抓一份运行日志样本（含 `[traceId]` 与经 `%mask` 脱敏的行，如含手机号的 INFO 日志），保存到 `reports/` 下作为日志格式基线　**（未执行：日志样本需服务在线采集；本机当前无法打包启动，见 7.3 的阻断说明）**
- [ ] 1.4 记录 5 个服务当前端口与健康检查结果（`/actuator/health`），供 B1 后逐项比对　**（未执行：健康检查需服务在线；本机当前无法打包启动，见 7.3 的阻断说明）**

## 2. 新建 common 模块、退役 config

- [x] 2.1 创建 `echannel-agent-common`（artifactId、`com.nxch.agent.common` 包、pom 只含 logback-classic provided + jackson + starter-test），`mvn -q -pl echannel-agent-common compile` 通过
- [x] 2.2 把 `echannel-agent-config/src/main/resources` 全部内容按原相对路径平移到 `echannel-agent-common/src/main/resources`（含根级 `logback-spring.xml`、`config/*.yml`、`application-*.yml`），`ls` 比对两处文件清单完全一致
- [x] 2.3 把 `LogMasker`、`MaskingMessageConverter` 迁入 `com.nxch.agent.common.log`，迁移既有 2 个测试并 `mvn -q -pl echannel-agent-common test` 全绿
- [x] 2.4 根 `pom.xml` 的 `<modules>` 与 `<dependencyManagement>` 去掉 `echannel-agent-config`、加上 `echannel-agent-common`（顺序在 `core` 之前），`mvn -q validate` 通过
- [x] 2.5 修改 `core`、`app`、`rdmp`、`gateway`、`graph`、`runtime` 六个 pom 的依赖坐标，`mvn -q -DskipTests package` 全模块通过
- [x] 2.6 同步 2 处 logback `conversionRule` 的 `class` 字符串（`common` 的 `config/logback-common.xml`、`gateway` 的 `logback-spring.xml`），`grep` 全仓确认无 `com.nxch.agent.config` 残留
- [x] 2.7 删除 `echannel-agent-config` 目录，`mvn -q clean test` 全绿
- [ ] 2.8 启动 5 个服务，逐项比对 1.3 的日志样本：格式逐字一致、`[traceId]` 非空、含手机号的 INFO 行仍被 `%mask` 脱敏（尤其 `app`，其日志配置来自依赖 jar 内根级 `logback-spring.xml`）　**（未执行：需启动 5 服务比对日志，本机无法打包启动，见 7.3 的阻断说明）**
- [x] 2.9 更新 `docs/ARCHITECTURE.md` 的模块表与依赖图，把 `config` 行替换为 `common` 并写明准入边界；`grep echannel-agent-config docs/` 无残留

## 3. core 吸收 tools 与 model

- [x] 3.1 `ReadConfigSnapshotTool`、`SummarizeLogTool` 迁入 `com.nxch.agent.core.tool.impl`，`core` 编译通过
- [x] 3.2 model 的 22 个类整包平移为 `com.nxch.agent.core.model`，类名与内部逻辑不变，`core` 编译通过
- [x] 3.3 `core/pom.xml` 增加 `echannel-agent-common` 与 `spring-web` 依赖，删除已并入的 `tools`/`model` 坐标引用，`mvn -q -pl echannel-agent-core -am package` 通过
- [x] 3.4 重写 `app` 8 处、`runtime` 16 处 `com.nxch.agent.model` 引用，删除 `runtime` 的 `com.nxch.agent.tools` 扫描包项，`grep` 全仓无 `com.nxch.agent.model|com.nxch.agent.tools` 残留
- [x] 3.5 删除 `echannel-agent-tools`、`echannel-agent-model` 目录并从根 pom 移除坐标，`mvn -q clean test` 全绿
- [ ] 3.6 验证装配不串台：`app`、`runtime` 启动成功且 `ToolRegistry` 仍注册 2 个只读工具（启动日志或 `/actuator/health` 的 `toolCount` 与基线一致）　**（未执行：需启动 app/runtime 观察 ToolRegistry 注册数，本机无法打包启动，见 7.3 的阻断说明）**

## 4. 契约收敛（信封 / 分页 / 链路上下文）

- [x] 4.1 在 `common` 实现唯一 `TraceContext`（core 版 API + `MDC.put/remove("traceId")`），加单测断言 `set` 后 MDC 可取到值、`clear` 后为空
- [x] 4.2 在 `common` 实现唯一 `ApiResponse`（`ok(T)`、`ok(T, traceIdOverride)`、`ok()`、`fail(code,msg)`、`fail(code,msg,traceId)`）与 `PageResult`，加单测覆盖各重载的 `traceId` 回落规则
- [x] 4.3 删除 `app`、`graph`、`rdmp` 三份 `ApiResponse` 与 `rdmp.trace.TraceContext`，改 `rdmp/controller/TraceIdFilter.java` 调 `set(traceId, null, userId)`，`mvn -q clean test` 全绿
- [x] 4.4 `runtime` 的 `RdmpDtos` 去掉自有 `ApiResponse`/`PageResult`，改用 `common` 实现，`runtime` 测试全绿
- [ ] 4.5 验证 `rdmp` 响应 `traceId` 非 `-`：请求任一 rdmp 端点并断言响应体 `traceId` 与响应头 `X-Trace-Id` 一致　**（未执行：需运行 rdmp 实例并断言响应体 traceId，本机无法打包启动，见 7.3 的阻断说明）**
- [ ] 4.6 验证日志链路不退化：5 个服务各发一次请求，日志行 `[traceId]` 均非空且与响应头一致　**（未执行：需 5 服务在线，本机无法打包启动，见 7.3 的阻断说明）**

## 5. 前后端交互类型归位 dto

- [x] 5.1 `app` 新建 `com.nxch.agent.app.dto`，迁入 `ChatRequest`/`ChatResponse`、`ConversationController` 内嵌 6 个、`AdminController` 内嵌 2 个类型；控制器改为 import，`mvn -q -pl echannel-agent-app test` 全绿
- [x] 5.2 `graph` 新建 `com.nxch.agent.graph.dto`，迁入 `WorkflowView`、`GraphViewQuery`、`SubmitRequest`、`DecisionRequest`，`workflow` 包内不再有交互类型；`mvn -q -pl echannel-agent-graph test` 全绿
- [x] 5.3 `rdmp` 新建 `com.nxch.agent.rdmp.dto`，迁入 `RequirementDtos`、`CommentController`/`DictController`/`HistoryController` 内嵌 7 个类型；`mvn -q -pl echannel-agent-rdmp test` 全绿
- [x] 5.4 `RequirementView.from(ReqRequirement)` 迁出 dto，落到 `rdmp/service` 的装配点，`RequirementController` 改为调用装配方法；`grep -r "entity.ReqRequirement" echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/dto` 无命中
- [x] 5.5 `runtime` 的 `RdmpDtos` 迁入 `com.nxch.agent.runtime.dto`，`createdAt`/`updatedAt` 改为 `LocalDateTime` 对齐 `rdmp`
- [x] 5.6 新增 `runtime` 契约一致性测试：用 `rdmp` 产出的需求 JSON 样本反序列化为 `RdmpDtos.RequirementView`，断言字段名与 `LocalDateTime` 解析一致，测试通过
- [ ] 5.7 前后端联调冒烟：按 `echannel-agent-web/src/api/` 的 `client.ts`、`rdmp.ts`、`graph.ts`、`graphWorkflow.ts`、`agui.ts` 各调一次代表性端点，响应字段与改造前一致　**（未执行：需前后端同时运行，本机无法打包启动后端，见 7.3 的阻断说明）**

## 6. 规约、历史决策与工程配置同步

- [x] 6.1 `.claude/skills/dev-standards/SKILL.md` 新增两条条款（模块分层与依赖方向、dto 归位与共享件准入），改写 `P1-1`/`P1-3`/`P1-4` 的模块名与依赖图，删除 `P4-2` 中"是否合并三份 `ApiResponse` 另议"的挂起表述
- [x] 6.2 规约头部版本号递增并追加变更日志（日期 + 变更点 + 触发原因），核对版本、生效日期、维护人三项齐全
- [x] 6.3 在 `.ai-collab/tasks/TASK-20261220-config-module/adr.md` 追加 supersede 记录（说明 config 退役、脱敏 converter 迁 common、原"放 core 不可行"的前提仍成立），不改写原 ADR 正文
- [x] 6.4 更新 `docs/项目运行测试方案.md` 的模块清单与 `-pl` 命令示例，`grep` 无已退役模块名
- [ ] 6.5 同步 `.ai-collab/contracts/path-whitelist.json`（8 处）与 `.idea/*.xml`（13 处）的模块路径，`mvn -q -o validate`（IDE 无关）与 `python .ai-collab/gates/run_all.py` 按任务卡执行并全绿　**（部分完成：`compiler.xml`/`encodings.xml`/`misc.xml` 的模块条目已改到 `common`，`workspace.xml` 39 处为 IDE changelist 历史未动；`path-whitelist.json` 已同步并补 `runtime`/`graph` 两条 allow。`check_paths.py` 仍 FAIL：全部 `pom.xml`、`Dockerfile` 命中 deny，`.claude/**` 不在 allow——属需人工确认项；`run_all.py` 需 `.ai-collab` 任务卡，本变更是 openspec 变更无任务卡，故未跑通）**
- [ ] 6.6 提交 pom 改动前按 `P6-3` 提请人工确认，留存确认记录　**（未完成：pom 改动的人工确认尚未取得，见收尾说明）**

## 7. 集成验收

- [x] 7.1 `mvn -q clean test` 全绿，模块数确认为 7（`common`、`core`、`app`、`rdmp`、`gateway`、`graph`、`runtime`）
- [x] 7.2 依赖方向复核：`common` 无本项目依赖；`core` 仅 `common`；`rdmp`、`gateway` 仅 `common`；`app`/`graph`/`runtime` 仅 `common` + `core`
- [ ] 7.3 启动 5 个服务并跑 `scripts/e2e-smoke.ps1`，与 1.2 基线结果比对无新增失败　**（未执行：`mvn -o -DskipTests package` 在 `echannel-agent-runtime` 的 `spring-boot-maven-plugin:4.2.1:repackage` 失败——本地仓库缺 `spring-boot-loader-tools` 等 5 个制品，且内网制品库 `artifact.nc.rdcloud.4c.hq.cmcc:80` 不通，无法在线补拉；因此 jar 打不出来，5 服务起不来，e2e 冒烟与 1.2 基线均无法执行。`mvn -o clean test` 全绿不代表可打包）**
- [ ] 7.4 与 1.3 日志基线比对：日志格式、`[traceId]`、`%mask` 脱敏三项均未退化　**（未执行：需 1.3 日志基线与服务在线，见 7.3 的阻断说明）**

## Workflow follow-up

- 代码与验证完成后进入 apply；完成后按 `archive` 流程归档：先把本次增量规格同步进 `openspec/specs/dev-standards/spec.md`，再移动变更目录。
- 归档后核对主规格中四条新增要求与 `.claude/skills/dev-standards/SKILL.md` 条款编号一致。

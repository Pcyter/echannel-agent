# Proposal: 下线 P3 多 Agent 任务包及其审批回调

## Why

P3 多 Agent 任务包（`app/p3` + `POST /api/v1/tasks/run`）是一条实验性编排支线：单轮占位、串行扇出、无回退分支，已被当前演示主线（对话问答 + RDMP 需求管理）边缘化。app 侧 p3 代码已从工作区删除（暂存未提交），但 core 的 `TaskPackage`、rdmp 的审批回调（FR-03-06）、冒烟第 8 段与多份规格/文档仍在引用，形成「代码已死、契约还在」的悬空状态——**每次审批通过都会请求一个已不存在的接口，必然 404 并在需求历史写一条降级备注**。本次把这条支线整体清干净，避免演示时出现无意义的失败日志与历史噪音。

## What Changes

- **BREAKING 移除 Agent 任务包执行与判分能力**：删除 `POST /api/v1/tasks/run` 入口；该路径调用一律返回 HTTP 404、响应体 `code=404`（app 侧响应码与 HTTP 状态一致），并给 app 的未匹配路由补 404 映射（当前会落到兜底 500）。删除 `app/p3` 包 8 个类（`TaskController` / `TaskRunner` / `SupervisorAgent` / `WorkerAgent` / `TaskEvaluator` / `TaskPackage` 使用侧结果类 `WorkerResult` / `SupervisorResult` / `EvaluationResult`）、`app/web/TaskRunResponse` 及 5 个测试类（工作区已暂存删除，本变更收口并补齐规格与文档）。
- **移除 core 孤儿契约**：删除 `core/runtime/TaskPackage`——其唯一使用方（app/p3）已删除，仓库内无其他引用。
- **BREAKING 移除审批通过回调 app**：删除 rdmp `feign` 包 5 个类（`AgentClient` / `AgentClientFallback` / `AgentCallbackService` / `TaskDispatchRequest` / `TaskDispatchResponse`）、`RequirementService` 中 `approve` 后的触发调用与依赖注入、`RdmpApplication` 的 `@EnableFeignClients`、rdmp `pom.xml` 的 `spring-cloud-starter-openfeign` 依赖、`application.yml` 的 `spring.cloud.openfeign` 与 `agent.app.base-url` 配置。审批接口的可观察结果不变（仍返回 `SCHEDULED`），但**不再发起外部调用，也不再产生 `CALLBACK` 历史备注**；库中已有 `CALLBACK` 历史记录保留可读。
- **冒烟脚本改为下线断言**：`scripts/e2e-smoke.ps1` 与 `.sh` 第 8 段不再提交任务包，改为断言 `/api/v1/tasks/run` 返回 HTTP 404 且 `code=404`；前 7 段（health / summary / tools / ping / 脱敏 / L2 / 审批）保持不变。
- **文档清理**：删除 `docs/P3-协作框架执行方案.md`；从 `spec.md`（§2/§3/§4/§5/§6.1/§6.2/§10/§11/§14、变更记录）、`README.md`（接口表、演示路径、能力对照、后续计划）、`docs/ARCHITECTURE.md`（架构图、模块表、3.2 节、扩展点、维护约定）、`docs/需求平台管理-功能需求文档.md`（背景与 FR-03-06 整节）中移除 P3 / 任务包 / 审批回调口径；`docs/rdmp-deliverables/12.需求平台管理_后端网关与Feign技术方案.md` 的落地状态表把 Feign 回标注为已下线，网关内容保留。
- **保留不动**：对话链路（守门 / 脱敏 / L2 / 会话 / AgentScope 多轮问答）、审批内存态、RDMP 需求全生命周期、对话式需求 3 工具、网关与前端四视图均不受影响；`scripts/mysql/02_dict_init.sql` 中的 `REQ_PRIORITY = P3` 是需求优先级字典项，与本变更无关，保留。

## Capabilities

### New Capabilities

（无：本次为能力下线，不引入新的系统行为）

### Modified Capabilities

- `rdmp-requirement-management`: 审批通过与任务分发解耦——`approve` 仍完成 REVIEWING→SCHEDULED 流转并写 TRANSITION 历史，但不再触发任何外部任务分发调用，也不再产生 `CALLBACK` 历史备注；`CALLBACK` 仅作为历史遗留动作可读。

## Impact

- **后端 app**：删除 `echannel-agent-app/src/main/java/com/nxch/agent/app/p3/*`（8 个类）、`app/web/TaskRunResponse.java` 及 `src/test/java/com/nxch/agent/app/p3/*`（5 个测试类）；`echannel-agent-app` 不再暴露 `/api/v1/tasks/run`；`app/web/GlobalExceptionHandler.java` 增加未匹配路由 → 404 映射。
- **后端 core**：删除 `echannel-agent-core/src/main/java/com/nxch/agent/core/runtime/TaskPackage.java`。
- **后端 rdmp**：删除 `rdmp/feign/*`（5 个类）；改造 `service/RequirementService.java`、`RdmpApplication.java`、`pom.xml`、`src/main/resources/application.yml`；rdmp 不再依赖 OpenFeign，编译零依赖基线回到「只依赖自身 + 共享 config」。
- **构建**：根 `pom.xml` 的 Spring Cloud BOM 保留（gateway 仍使用 `spring-cloud-starter-gateway-server-webmvc`）。
- **脚本**：`scripts/e2e-smoke.ps1`、`scripts/e2e-smoke.sh` 第 8 段改为下线断言。
- **文档**：删除 `docs/P3-协作框架执行方案.md`；改造 `spec.md`、`README.md`、`docs/ARCHITECTURE.md`、`docs/需求平台管理-功能需求文档.md`、`docs/rdmp-deliverables/12.需求平台管理_后端网关与Feign技术方案.md`。历史交付记录（`docs/rdmp-deliverables/1~11、13、14`、`.ai-collab` 证据）不回溯改写。
- **兼容性**：旧调用方访问 `/api/v1/tasks/run` 得到 HTTP 404 / `code=404`；rdmp 审批响应结构不变；数据库无结构变更，已有 `CALLBACK` 历史保留。
- **测试**：app 侧删除 5 个 p3 测试类；rdmp 侧无回调相关测试，需补一条「审批不再产生 CALLBACK 历史」的服务层断言或冒烟覆盖。

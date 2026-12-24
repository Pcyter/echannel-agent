# Tasks

## 1. 停机 app 侧任务包入口与孤儿契约

- [x] 1.1 核对工作区已暂存的 14 个删除（`app/p3` 8 类、`app/web/TaskRunResponse`、5 个测试类），确认随本次变更一并提交；验证：`git status --short` 中这些路径只显示为删除，无残留修改
- [x] 1.2 删除 `echannel-agent-core/src/main/java/com/nxch/agent/core/runtime/TaskPackage.java`；验证：`grep -rn "TaskPackage" --include=*.java` 仅剩 rdmp DTO 注释，`mvn -q -pl echannel-agent-core -am -DskipTests compile` 通过
- [x] 1.3 在 `echannel-agent-app/src/main/java/com/nxch/agent/app/web/GlobalExceptionHandler.java` 增加 `NoResourceFoundException` → HTTP 404 + `ApiResponse.fail(404, "接口不存在或已下线。")`；验证：`mvn -q -pl echannel-agent-app -am -DskipTests compile` 通过，且新增处理器有对应断言（可由 3.1 冒烟覆盖）
- [x] 1.4 复核 app 内无任务包残留：验证：`grep -rn "tasks/run\|TaskRunner\|SupervisorAgent\|WorkerAgent\|TaskEvaluator" echannel-agent-app/src` 无命中

## 2. 下线 rdmp 审批回调链路

- [x] 2.1 `RequirementService` 去掉 `agentCallbackService` 字段、构造参数与 `approve` 分支调用（保留 TRANSITION 历史写入）；验证：`mvn -q -pl echannel-agent-rdmp -DskipTests compile` 通过
- [x] 2.2 删除 `echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/feign/` 下 5 个类；`RdmpApplication` 移除 `@EnableFeignClients` 与回调相关注释；`pom.xml` 移除 `spring-cloud-starter-openfeign`；`application.yml` 移除 `spring.cloud.openfeign` 与 `agent.app.*`；验证：`grep -rn "openfeign\|EnableFeignClients\|agent.app" echannel-agent-rdmp` 无命中，编译通过
- [x] 2.3 补 rdmp 服务层断言：`approve` 成功后历史只有 TRANSITION、不出现 `CALLBACK`；验证：`mvn -q -pl echannel-agent-rdmp test` 通过且新增用例被执行
- [x] 2.4 更新 `docs/需求平台管理-功能需求文档.md`：删除 FR-03-06 整节与 §1.1 背景中的回调口径；验证：`grep -n "FR-03-06\|tasks/run\|P3 任务包" docs/需求平台管理-功能需求文档.md` 无命中

## 3. 冒烟脚本改为下线断言

- [x] 3.1 改写 `scripts/e2e-smoke.ps1` 第 8 段：用 `try/catch` 捕获 404，断言状态码为 404 且响应体 `code=404`；验证：启动 app（local profile）执行脚本，8 段全部通过
- [x] 3.2 改写 `scripts/e2e-smoke.sh` 第 8 段：用 `curl -s -o body -w "%{http_code}"` 断言 404，不再使用 `-f`；验证：同一环境执行 `.sh` 8 段全过
- [x] 3.3 审批链路回归：在 MySQL + rdmp + app 可用时执行 `scripts/smoke-rdmp.sh`，断言审批返回 `SCHEDULED` 且 rdmp 日志无 `[FR-03-06]`；环境不可用时以 2.3 单测结果替代并记录原因

## 4. 产品文档与规格同步

- [x] 4.1 删除 `docs/P3-协作框架执行方案.md`；验证：`git status --short docs/` 显示该文件为删除，`Test-Path docs/P3-协作框架执行方案.md` 为 False
- [x] 4.2 修订 `spec.md`：删除 FR-AG-08、FR-RD-06 及 §2/§3/§4/§5/§10/§11/§14 中 P3/任务包/审批回调口径，追加 V2.2 变更记录；验证：`grep -n "FR-AG-08\|FR-RD-06\|tasks/run" spec.md` 仅出现在 V2.2 变更记录与 §10.1「已下线」对照行
- [x] 4.3 修订 `README.md`：删除任务包接口行、审批回调说明、多 Agent 能力行与后续计划项；验证：`grep -n "tasks/run\|任务包\|回调" README.md` 无命中
- [x] 4.4 修订 `docs/ARCHITECTURE.md`：删除架构图 P3 节点、模块表中的 p3、3.2 节、扩展点与维护约定中的 P3 条目、冒烟 8 段描述；验证：`grep -n "P3\|任务包" docs/ARCHITECTURE.md` 仅保留 §3.2「已下线」说明
- [x] 4.5 在 `docs/rdmp-deliverables/12.需求平台管理_后端网关与Feign技术方案.md` 的落地状态表把「rdmp Feign 回调 app」标注为已下线（保留网关内容）；验证：该行状态显示「已下线」且文档不再把回调描述为现行能力

## 5. 全量验证与收口

- [x] 5.1 `mvn -q test` 全绿（删除 5 个 p3 测试类后用例数相应减少，无失败）
- [x] 5.2 `mvn -q -DskipTests package` 出包成功
- [x] 5.3 `openspec validate remove-p3-task-package --strict` 通过
- [x] 5.4 全仓复核：`git grep -nE "TaskPackage|tasks/run|AgentCallback|app\.p3" -- "*.java" "*.yml" "*.sh" "*.ps1" "*.xml"` 仅命中 `scripts/e2e-smoke.*` 第 8 段的「已下线」断言本身，无残留实现

## Workflow follow-up

- 评审通过后按项目规范执行 `openspec archive remove-p3-task-package`，并确认主规格 `rdmp-requirement-management` 已合并本次新增的两条需求。

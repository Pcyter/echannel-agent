# Tasks

## 1. 删除前置核对

- [x] 1.1 全仓核对审批链路引用面：`grep -rn "ApprovalService\|ApprovalRequest\|ApprovalState\|AdminDtos\|ApprovalView\|admin/approvals" --include=*.java --include=*.ts --include=*.vue --include=*.ps1 --include=*.sh`，确认命中集合只落在 `AdminController`、`AdminDtos`、core `approval` 包、`ApprovalServiceTest`、`AdminControllerTest`、`ApprovalsPanel.vue`、`RequirementsView.vue`、`api/client.ts`、`types.ts`、两个 smoke 脚本与三处文档；出现集合外命中即暂停并回报
- [x] 1.2 记录删除前基线：`GET /api/v1/admin/tools` 与 `GET /api/v1/admin/health/summary` 的返回体逐字段存档（用于 D7 的"字段一致"验收）；验证：两份 JSON 存档落盘到变更目录，字段数与值可逐项比对

## 2. 后端删除与配置清理

- [x] 2.1 `AdminController` 删除 `pendingApprovals`/`submitApproval`/`decide` 三个方法与 `approvalService` 字段，移除对应 Javadoc、`INFO` 日志与 import；`summary` 只移除 `data.put("pendingApprovals", ...)` 一行，其余字段与 `tools` 方法不动；验证：`mvn -q -pl echannel-agent-app -am -DskipTests compile` 通过，且类内不再出现 `approval` 字样
- [x] 2.2 删除 `echannel-agent-app/.../dto/AdminDtos.java` 整文件（只含两个审批 DTO）；验证：全仓 `AdminDtos` 引用为 0，编译通过
- [x] 2.3 删除 core `approval` 包（`ApprovalService`、`ApprovalRequest`、`ApprovalState`）；验证：`grep -rn "core.approval" --include=*.java` 命中为 0，且 `RiskLevel` 等仍在用的类型未受影响
- [x] 2.4 删除配置项：app `application.yml` 的 `agent.approval.timeout-minutes` 与 runtime 同名孤儿键；验证：两份 `application.yml` 中 `approval` 命中为 0，服务启动无 `Could not resolve placeholder` 类报错
- [x] 2.5 测试随实现一起调整：删除 `ApprovalServiceTest` 整文件；`AdminControllerTest` 去掉审批提交/决策/列表 4 例、`pendingApprovals` 断言与审批相关 mock，保留并复核 `tools`/`summary` 其余字段断言；验证：`mvn -o clean test` 全绿，测试类与用例数变化与删除项一一对应

## 3. 前端删除

- [x] 3.1 删除 `echannel-agent-web/src/components/ApprovalsPanel.vue` 整文件；验证：文件不存在，全仓 `ApprovalsPanel` 引用为 0
- [x] 3.2 `RequirementsView.vue` 去掉 `ApprovalsPanel` 的 import 与模板引用，标题行动作区保留「当前用户 / 切换 / 新建需求」；验证：`npm run build` 通过，页面标题行按钮数量与设计 D4 一致
- [x] 3.3 `api/client.ts` 删除 `approvals()`/`decide()` 与对应 import，`types.ts` 删除 `ApprovalView` 及 `HealthSummary.pendingApprovals`，app 内置静态页 `static/index.html` 删除「待审批」渲染行；验证：全仓 `ApprovalView`、`pendingApprovals`、`/admin/approvals` 在源码与静态页命中为 0
- [x] 3.4 前端整体构建与静态检查通过；验证：`npm run build` 退出码 0，无需人工点验的编译错误为 0

## 4. 脚本与文档同步

- [x] 4.1 `scripts/e2e-smoke.ps1` 删除审批段，剩余段连续重排编号；验证：脚本可执行，段数与各段断言在运行前静态核对一致
- [x] 4.2 `scripts/e2e-smoke.sh` 同上；验证：`bash -n scripts/e2e-smoke.sh` 语法通过，段数与 ps1 版一致
- [x] 4.3 `README.md` 删除接口表 3 行（`GET/POST /api/v1/admin/approvals`、`POST .../decide`）与「审批（内存态）」能力行；验证：`grep -n "admin/approvals" README.md` 命中为 0，接口表其余行未改动
- [x] 4.4 `echannel-agent-web/README.md` 删除调用 `decide` 的说明；验证：该文件 `admin/approvals` 命中为 0
- [x] 4.5 根目录 `spec.md` 只改该能力相关行：删审批能力行，`FR-AG-05` 的 summary 字段清单去掉 `pendingApprovals`，不整体改写；验证：`git diff -- spec.md` 仅含删除行与 FR-AG-05 一处字段清单修改，无其它章节改动

## 5. 集成验收

- [x] 5.1 端点下线验证：`GET /api/v1/admin/approvals`、`POST /api/v1/admin/approvals`、`POST /api/v1/admin/approvals/{id}/decide` 均返回 404；`GET /api/v1/admin/tools`、`GET /api/v1/admin/health/summary` 仍返回 200
- [x] 5.2 保留端点无回归：`tools` 返回体与 1.2 存档逐字段一致；`summary` 除 `pendingApprovals` 外逐字段一致，且该字段在新返回体中不存在
- [x] 5.3 冒烟全通过：`scripts/e2e-smoke.ps1` 全段通过，覆盖工具清单、运行摘要、对话、需求、网关转发；无因删段导致的跳号或漏测
- [x] 5.4 规格与文档一致：`openspec validate remove-legacy-inmemory-approval --strict` 退出码 0；`grep -rn "admin/approvals" README.md echannel-agent-web/README.md spec.md` 命中为 0

## Workflow follow-up

- 评审通过后归档：先把两份 delta（`ops-observability`、`dev-standards`）同步进主规格，再移动变更目录到 `openspec/changes/archive/`，避免主规格残留已失效的「审批接口入口日志」与 `ApprovalService` 例外条目。
- 归档后提交 Git（一条提交覆盖后端、前端、脚本与文档，便于整体回退）。

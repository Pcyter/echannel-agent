# Proposal: 清理早期演示残留的内存态审批链路

## Why

`/api/v1/admin` 下并存着两类能力：只读的运维面（`/health/summary`、`/tools`）与一条**早期演示用的内存态人工审批**（`/approvals` 三件套）。后者已无业务产出：`ApprovalService.submit(...)` 在全仓唯一的调用点就是 `AdminController` 自己的 `POST /approvals`，而 Web 前端从不调用该 POST；于是需求页那个「待审批」浮层恒为空，点通过/拒绝也只改内存状态，不驱动任何落库或工具放行。

同时，控制台实际在用的审批已经换成图工作流的 `AWAITING_APPROVAL`（真驱动落库与驳回）。两套并行语义会让后来人分不清哪套算数，也为 `ops-observability` 留下了一条以「审批提交/决策接口」举例的入口日志场景。用户已确认该链路属早期演示残留，本次整体下线。

## What Changes

- **删除 3 个对外端点（BREAKING，仅影响演示客户端）**：`GET /api/v1/admin/approvals`、`POST /api/v1/admin/approvals`、`POST /api/v1/admin/approvals/{id}/decide`。
- **删除后端实现**：core 的 `approval` 包（`ApprovalService`、`ApprovalRequest`、`ApprovalState`）、app 的 `dto/AdminDtos`（只含两个审批 DTO），以及 `AdminController` 中的 `approvalService` 依赖与相关 Javadoc/日志；`AdminController` 只保留 `tools` 与 `summary` 两个只读端点。
- **删除前端承载**：`ApprovalsPanel.vue` 整文件、`RequirementsView.vue` 的引用与标题行按钮、`api/client.ts` 的 `approvals()`/`decide()`、`types.ts` 的 `ApprovalView`。
- **同步脚本与文档**：`scripts/e2e-smoke.ps1`/`.sh` 中审批段落、`README.md` 接口表 3 行与「审批（内存态）」能力行、`echannel-agent-web/README.md` 中调用 `decide` 的说明，以及 `spec.md` 中该能力的描述。
- **保留端点与字段**：`GET /api/v1/admin/health/summary` 与 `GET /api/v1/admin/tools` 的路径、其余字段与调用方（Web 控制台、`e2e-smoke`、agent-eval 基准）不动；`summary` 的 `pendingApprovals` 字段随本次下线一并移除——该字段唯一取值来源就是内存态审批的待决数量，保留它只能填假 0。
- **前端与静态页同步**：`types.ts` 的 `HealthSummary.pendingApprovals` 与 app 内置静态页 `static/index.html` 的「待审批」行一并删除。
- **明确非目标**：不触碰图工作流的 `AWAITING_APPROVAL` 审批语义，不改工具写授权与守门链路，不重命名 `/api/v1/admin` 前缀。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

- `ops-observability`: 「HTTP 入口层须有必要日志」的示例不得再以已下线的内存态审批提交/决策接口举证；改为以保留的写入口（需求提交与评审决策）举例，保持「入口层至少一条含 traceId 与业务标识的 INFO」的口径不变。
- `dev-standards`: 「允许保留手写构造器」的例外清单移除 `ApprovalService`（该类随本次下线，例外条目失效），不改变条款本身的判定规则。

## Impact

- **接口**：删除 3 个 `/api/v1/admin/approvals*` 端点；`/tools` 契约不变；`/health/summary` 移除 `pendingApprovals` 字段，其余字段不变。
- **代码**：`echannel-agent-app`（`AdminController`、`AdminDtos`）、`echannel-agent-core`（`approval` 包）、`echannel-agent-web`（`ApprovalsPanel.vue`、`RequirementsView.vue`、`api/client.ts`、`types.ts`）。
- **测试**：删除 `ApprovalServiceTest` 整文件；`AdminControllerTest` 去掉审批相关的 3–4 例，保留 `tools` 与 `summary` 断言。
- **脚本 / 文档**：`scripts/e2e-smoke.ps1`、`scripts/e2e-smoke.sh`、`README.md`、`echannel-agent-web/README.md`、`spec.md`。
- **依赖 / 数据 / 部署**：无新增或删除依赖，无数据库结构与落盘格式变更，五进程与 `-Embedded` 拓扑不变。

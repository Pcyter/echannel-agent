# Design

## Context

见 `proposal.md - Why`。设计上需要处理的现状约束：

- `AdminController` 目前 5 个端点共用一份依赖（`ToolRegistry`、`ApprovalService`、`SessionStore`、`AgentProperties`），其中 `tools`/`summary` 被前端、`e2e-smoke`、agent-eval 基准三方依赖，不能被牵连。
- `agent.approval.timeout-minutes` 在 app 与 runtime 两份 `application.yml` 里都有；app 侧由 `ApprovalService` 的 `@Value` 消费，runtime 侧没有任何消费者（孤儿配置）。
- `AdminDtos` 里只有两个审批 DTO；`ApprovalState` 除审批链路外无引用。
- 前端「待审批」有两个来源：`ApprovalsPanel`（内存态，无生产者）与需求抽屉里的图工作流中断（`AWAITING_APPROVAL`，真在用）。本次只下线前者。
- `GET /health/summary` 的 `pendingApprovals` 字段取值就是 `approvalService.pending().size()`，删掉审批服务即无来源；该字段另有三个消费点：Web `types.ts` 的 `HealthSummary`、app 内置静态页 `static/index.html` 的「待审批」行、`AdminControllerTest` 的断言。

## Goals / Non-Goals

**Goals:**

- 一次性删净内存态审批链路，不留弃用壳、不留兼容分支、不留无人读的配置项。
- 保留 `/health/summary`、`/tools` 的路径、字段与调用方完全不变。
- 删除后仓库里只剩一套审批语义（图工作流中断）。

**Non-Goals:**

- 不重构 `/api/v1/admin` 前缀，不动 `AdminController` 的保留端点。
- 不改图工作流审批、工具写授权与守门链路。
- 不为被删能力提供替代面板或迁移接口。

## Decisions

**D1 以端点与引用链为界整链删除，不按模块零散删。**
从 3 个端点出发把引用链走完：端点 → `AdminDtos` → `approval` 包 → `ApprovalServiceTest` → `AdminControllerTest` 的审批用例 → 前端 `ApprovalsPanel`/`client.ts`/`types.ts` → `e2e-smoke` 段 → 文档。选它而不选「先保留端点、只删界面」的原因：保留无生产者的端点等于保留一个永远不会被正确使用的写接口，比删掉更容易误导后来人。

**D2 配置项随实现一起删。**
删 app `application.yml` 的 `agent.approval.timeout-minutes`（`@Value` 消费方随 `ApprovalService` 一起删）与 runtime 同名孤儿键。选它而不选「留着备用」的原因：无人读取的配置项会在下次排查时被当成有效开关。

**D3 `AdminController` 只减依赖，并移除失去来源的 `pendingApprovals` 字段。**
删 `approvalService` 字段与相关 Javadoc/日志，`@RequiredArgsConstructor` 自动收缩构造器；`tools` 的方法体、路径、返回字段不动；`summary` 的其余字段（`env`/`modelProvider`/`sessionStore`/`toolCount`/`guardDefaultClass`）不动，只移除 `pendingApprovals`。选它而不选「保留字段恒填 0」的原因：恒 0 是假数据，与本项目「失败/降级必须诚实呈现」的一贯口径相反；也不选「改由图工作流待审批数填充」——那是 app 跨服务调 `:8085` 的新增能力，超出本次清理范围。

**D3.1 `pendingApprovals` 的三个消费点同批删除。**
`types.ts` 的 `HealthSummary.pendingApprovals`、app 内置静态页 `static/index.html` 的「待审批」行、`AdminControllerTest` 对该字段的断言，与后端字段在同一个提交内删完，避免留出「字段没了但界面还在读」的中间态。

**D4 前端只删不补。**
删 `ApprovalsPanel.vue` 及 `RequirementsView` 的引用，标题行保留「当前用户 / 切换 / 新建需求」。不新增替代面板：待审批语义已在需求抽屉的图工作流中断里，重复呈现会让用户分不清哪套算数。

**D5 冒烟脚本删段并重排编号。**
`e2e-smoke.ps1`/`.sh` 删除审批段后按剩余段重新编号，保证「工具清单、运行摘要、对话、需求、网关转发」覆盖不退化；验收时以段数与断言项共同核对。

**D6 文档三处同步，不重写整篇。**
`README.md` 删接口表 3 行与「审批（内存态）」能力行；`echannel-agent-web/README.md` 删 `decide` 说明；根目录 `spec.md` 是历史基线文档，只删该能力相关行，不做整体改写。

**D7 验收用「端点为界」的四条硬证据。**
`GET /api/v1/admin/approvals` 与 `POST /api/v1/admin/approvals` 返回 404；`tools` 返回体与删除前逐字段一致，`summary` 除 `pendingApprovals` 外逐字段一致且该字段不再出现；`mvn test` 全绿；`e2e-smoke` 全段通过、前端构建通过。

## Risks / Trade-offs

- **外部仍可能有人手工调过 `POST /approvals` 灌演示数据** → 该端点无业务后果，删除后仅返回 404；README 与 demo 脚本同步，属演示件范畴，无数据迁移。
- **删 core `approval` 包波及别处** → 已全仓核对：`ApprovalState`/`ApprovalRequest`/`ApprovalService` 仅被 `AdminController`、`AdminDtos` 与两个测试引用；实施时以 `grep` 零引用作为删除前置条件。
- **`e2e-smoke` 段号重排易错** → 删除后按剩余段连续编号，并在验收里核对段数与各段断言，避免出现「跳号但无人发现」。
- **`summary` 少一个字段会波及界面与文档** → 三个消费点（Web `types.ts`、app 内置静态页、`AdminControllerTest`）同批删除；根 `spec.md` 的 FR-AG-05 字段清单同步去掉该字段，避免文档仍写着旧契约。
- **`spec.md` 与 `openspec/specs` 双份文档漂移** → 本次只删根 `spec.md` 的相关行并在 tasks 里明确范围，不顺手改其它章节。

## Migration Plan

1. 后端删除与依赖收缩（同一提交内完成，避免中间态编译不过）。
2. 测试删除/改写后跑 `mvn -o clean test`。
3. 前端删除后跑构建。
4. 脚本与文档同步，跑 `e2e-smoke`。
5. **回退**：单次提交，`git revert` 即可完整恢复；无数据库、无落盘格式、无外部依赖变更，不需要数据迁移。

## Open Questions

无。是否保留 `/api/v1/admin` 前缀已在 D3 明确保留。

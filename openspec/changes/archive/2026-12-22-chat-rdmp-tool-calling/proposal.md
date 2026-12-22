# Proposal: 对话式 RDMP 工具调用（大模型整理 JSON）

## Why

对话页此前对写工具默认拒绝（`ToolNotAllowed / 授权`，见 UAT-4 与 `spec.md` R-08），用户无法在对话框完成需求与项目的创建、查询与审批/归档；已落地的 `LlmToolCallPlanner` 仅覆盖 3 个需求工具且仍需手动切换开关。本次将对话工具调用统一收敛到「大模型整理 JSON → 白名单授权 → 执行」，并补齐完整 6 个 RDMP 工具集。

## What Changes

- **新增 3 个项目工具**，与现有 3 个需求工具组成 6 工具集：
  - `rdmp_project_create`（WRITE，U01 `POST /api/v1/projects`）
  - `rdmp_project_query`（READ_ONLY，U02 `GET /api/v1/projects` / U03 详情）
  - `rdmp_project_archive`（WRITE，U04 `POST /api/v1/projects/{id}/archive`，对应「项目审批/冻结」；RDMP 项目无审批状态机，不新增状态机）
- **工具调用必须经大模型整理 JSON**：`POST /api/v1/chat` 的工具意图统一由 `LlmToolCallPlanner` 生成 `{"tool": "...", "arguments": {...}}` 后执行；**BREAKING**：移除 `RequirementIntentRouter` 作为工具调用旁路（原有 `llmToolCall=false` 的确定性「新增/审批/查询需求」不再直接触发工具；模型输出 `tool=null` 时返回含 reason 的低置信度澄清回复）。
- **放行范围固化为 6 个 RDMP 工具**：模型只能从该目录选择工具，幻觉工具名一律拒绝；READ_ONLY 两个查询工具默认放行，4 个 WRITE 工具仍须会话 `allowedTools` 显式授权（后端默认拒绝不变，UAT-4 未授权用例继续有效）。
- **前端授权开关升级**：移除 `llmToolCall` 模式开关（改为必经路径），授权勾选覆盖 4 个 WRITE 工具（新增需求、审批需求、创建项目、归档项目），默认不勾选；静态页与 Vue 对话页同步。
- **模型通道约束**：`mock` 通道不产出结构化 JSON，须配置真实模型（`newland` / `dashscope` / `ollama` / `agnes`）；mock 下工具调用明确降级为 `ToolCallInvalid / 参数`，不伪造成功。
- **文档与验收口径同步**：`spec.md` R-08 / §8.3、`docs/rdmp-deliverables/13`、`14.UAT测试执行报告.md` 更新为新链路与 6 工具用例。

## Capabilities

### New Capabilities

- `rdmp-dialogue-tool-calling`: 对话入口经大模型输出结构化工具调用 JSON，调用需求与项目的创建、查询、审批/归档六工具集，并强制白名单与显式授权边界。

### Modified Capabilities

无（当前 `openspec/specs/` 下无既有规格）。

## Impact

- **后端 app**：`RdmpClient`、`RdmpDtos`、`RequirementDialogueRuntime`、`LlmToolCallPlanner`、`ChatRequest`/`ChatController`、`RequirementIntentRouter`（移除工具调用旁路）、新增 `ProjectCreateTool`/`ProjectQueryTool`/`ProjectArchiveTool` 与项目 DTO。
- **后端 rdmp**：不改动 `ProjectController` / `RequirementController`（复用 U01-U06、U09、U04 既有 REST 接口）。
- **前端**：`echannel-agent-app/src/main/resources/static/index.html`、`echannel-agent-web/src/components/ChatPanel.vue`、`src/api/client.ts`。
- **测试**：`RequirementDialogueRuntimeTest`、`LlmToolCallPlannerTest` 扩展至 6 工具，新增项目工具单测；UAT-1/UAT-4 前提更新并补 6 工具授权/拒绝用例。
- **配置**：`agent.model.provider` 需指向真实模型通道；无新增 Maven 依赖（Jackson 已由 `spring-boot-starter-web` 提供）。

# Tasks

## 1. RDMP 项目客户端与工具

- [x] 1.1 在 `RdmpDtos` 增加 `CreateProjectRequest` / `ProjectView` / `ProjectDetail`，在 `RdmpClient` 增加 `TOOL_PROJECT_CREATE` / `TOOL_PROJECT_QUERY` / `TOOL_PROJECT_ARCHIVE` 常量及 U01/U02/U03/U04 调用（`code!=0` 统一转 `ToolException`）；验证：新增 `RdmpClientTest` 覆盖四个项目接口与 `1004`/`1001` 错误透出，`mvn -q -o test` 通过
- [x] 1.2 新增 `ProjectCreateTool`（WRITE，`projectCode`/`name`/`description`/`owner`）、`ProjectQueryTool`（READ_ONLY，`id` 可选走 U03 或 U02）、`ProjectArchiveTool`（WRITE，`id`），按 `AgentTool` 契约实现 `name`/`description`/`inputType`/`permission`/`invoke`；验证：三个工具的单元测试覆盖权限级别、必填校验、摘要输出与上游错误码透出

## 2. 单一大模型 JSON 工具链路

- [x] 2.1 将 `LlmToolCallPlanner` 的提示词工具目录收敛到 6 个 RDMP 工具（从 `ToolRegistry` 过滤），非目录工具名与幻觉工具一律拒绝；验证：`LlmToolCallPlannerTest` 断言目录恰好包含 6 个工具且非目录工具抛 `ToolNotAllowedException`
- [x] 2.2 `RequirementDialogueRuntime` 移除 `RequirementIntentRouter` 工具调用旁路，所有工具意图统一走「模型规划 JSON → `authorize()` → `bindInput()` → `ToolRegistry.invoke()`」，非工具对话委托 `DefaultAgentRuntime`；验证：`RequirementDialogueRuntimeTest` 覆盖 6 工具授权执行、4 个 WRITE 未授权拒绝（UAT-4 口径不变）、幻觉工具、非法 JSON、上游错误码进入 evidence
- [x] 2.3 `ChatRequest` 与 `ChatController` 移除 `llmToolCall` 字段与 `variables` 透传，保留 `allowedTools`；验证：编译及现有控制器测试通过，chat 请求不再依赖模式开关

## 3. 前端授权开关

- [x] 3.1 静态 `index.html` 与 Vue `ChatPanel.vue` / `api/client.ts` 移除「大模型整理 JSON 调工具」开关，将 WRITE 授权勾选扩展为 4 项（新增需求、审批需求、创建项目、归档项目），默认全不勾选，发送时仅携带已勾选工具名；验证：`npm run typecheck && npm run build` 通过，勾选后请求体 `allowedTools` 与勾选项一致、未勾选时为空数组

## 4. 文档与 UAT 口径同步

- [x] 4.1 更新 `spec.md` §8.3 与 R-08、`docs/rdmp-deliverables/13.对话式需求管理接口抽取.md`、`docs/rdmp-deliverables/14.UAT测试执行报告.md`：工具集扩展为 6 个、工具调用必经大模型 JSON、项目归档承担冻结语义、`mock` 通道不产出 JSON；验证：文档与增量规格 `specs/rdmp-dialogue-tool-calling/spec.md` 无冲突，UAT 用例覆盖 6 工具授权与拒绝

## 5. 集成验证

- [x] 5.1 配置真实模型通道（`newland`/`dashscope`/`ollama`/`agnes`），对 6 个工具逐一执行「授权成功 + 未授权拒绝」对话冒烟，并验证 `mock` 通道降级为 `ToolCallInvalid / 参数`；验证：`mvn -q -o test` 与 `npm run typecheck && npm run build` 全部通过，6 工具授权写入结果可在 RDMP 侧复核

## Workflow follow-up

- 评审通过后归档本变更，并将 `specs/rdmp-dialogue-tool-calling/spec.md` 同步到主规格。

# Tasks

## 1. 事实核对（版本说明只写代码与规格已证明的能力）

- [x] 1.1 核对 Graph 流程事实：新建链路 `submit → analyze → approval_opinion → [interruptBefore persist] → persist`、既有需求评审链路 `submit(mode=existing) → review_precheck → approval_opinion → [interruptBefore review_persist] → review_persist`、决策枚举 `APPROVE`/`MODIFY`/`REJECT`、驳回须附意见且不落库、审批人校验与检查点/幂等口径；验证：逐条对照 `RequirementApprovalGraph.java`、`ApprovalWorkflowService.java` 与 `openspec/specs/graph-requirement-workflow/spec.md`，结论一致
- [x] 1.2 核对 AgentScope 委托分析事实：`analyze` / `review_precheck` 经 A2A 1.0 按 runtime AgentCard 的 `requirement_analysis` 技能委托，runtime 以 AgentScope `ReActAgent` 完成多轮推理，返回结构化产物（`status`/`summary`/`risks`/`suggestions`/`taskId`），委托空写授权、`GetTask` 复用、失败保留任务标识、`agent.a2a.delegate-enabled=false` 可回退本地只读查询；验证：逐条对照 `A2aRequirementAnalysisDelegator.java`、`A2aRuntimeEndpoint.java`、`AgentScopeDialogueRuntime.java` 与 `a2a-agent-interop` 规格
- [x] 1.3 核对入口与边界事实：REST `POST /api/v1/workflows/requirements`、`GET .../{workflowId}`、`POST .../{workflowId}/decision`、A2A `POST /a2a`（`SendMessage`/`GetTask`）、MCP 工具面（`rdmp_requirement_search`/`rdmp_requirement_write_opinion`/`rdmp_requirement_persist`）与节点许可、流程视图只读接口、控制台 `VITE_WORKFLOW_WRITE_PATH=on` 写入口，以及「尚未实现」三项（审计落库、脱敏可逆映射表、审批落库与消息通知）；验证：与 README「需求审批 Graph 工作流（:8085）」「A2A / AG-UI 协议分工」「尚未实现（按 P0 清单）」及 `graph-workflow-viewer`、`console-requirement-write-path` 规格一致

## 2. README 版本说明落地

- [x] 2.1 在 `README.md` 简介段之后、`## 模块结构` 之前新增 `## 版本说明` 章节与 `### graph-v1.0` 条目，概述该版本交付：graph 工作流服务、需求提交/审批/驳回环节、节点经 A2A 对接 AgentScope 实现 ReAct 分析、辅助完成各节点任务；验证：`README.md` 中 `## 版本说明` 位于 `## 模块结构` 之前，章节包含上述四项能力点
- [x] 2.2 在 `graph-v1.0` 条目中补充版本边界（明确不含审计落库、脱敏可逆映射表、审批落库与消息通知）与指向既有章节的能力索引（不复制接口、命令与配置细节）；验证：条目内引用标题均存在于 `README.md`，且未出现与「尚未实现」章节冲突的表述
- [x] 2.3 统一术语与写法：使用 `AgentScope`、`ReActAgent`（不写「reactive」）、`StateGraph`、`HITL`、`A2A 1.0`、`MCP` 等与现有章节一致的名称，全部中文叙述、保留准确英文标识；验证：通读新增段落，术语与 README 既有章节一致，无未实现承诺

## 3. 交付验证

- [x] 3.1 验证新增章节中的章节引用可定位：逐条在 `README.md` 检索被引用标题（如 `需求审批 Graph 工作流（:8085）`、`A2A / AG-UI 协议分工`），确认无死链或错字；验证：每条引用均有对应标题命中
- [x] 3.2 运行 `openspec validate add-readme-graph-v1-release-notes --strict`，确认 `skip_specs: true` 的纯文档变更校验通过；验证：命令退出码为 0 且无 error
- [x] 3.3 用 `git diff -- README.md` 核对改动范围：仅新增「版本说明」章节，未改动既有章节的语义、命令、配置表；验证：diff 中无删除既有内容的行（除必要的空行/插入位置上下文外）
- [x] 3.4 抽查新增说明中的关键标识在仓库中确实存在（如 `echannel-agent-graph`、`/api/v1/workflows/requirements`、`requirement_analysis`、`rdmp_requirement_persist`、`VITE_WORKFLOW_WRITE_PATH`），避免写成不存在的能力名；验证：每个标识在源码/配置/既有 README 中可检索到

## Workflow follow-up

- 按项目评审要求完成评审后归档本次变更；本次 `skip_specs: true`，归档时无需同步主规格。
- 后续版本（如 `graph-v1.1`、`v2.x`）在 `## 版本说明` 章节按同一结构追加条目，并保持与已归档变更记录一致。

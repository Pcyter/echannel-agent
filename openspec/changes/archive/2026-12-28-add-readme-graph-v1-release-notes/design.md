# Design

## Context

见 `proposal.md` 的 Why。与本次实现相关的现状与约束：

- `README.md` 当前结构为：简介 → 模块结构 → 内网演示（推荐入口）→ 启动 → 关键配置 → 接口 → 对话流式调用链 → 需求审批 Graph 工作流（:8085）→ A2A / AG-UI 协议分工 → 验收 → 安全设计落地位置 → 与 v2.0 方案的差异 → 尚未实现（按 P0 清单）。`## 需求审批 Graph 工作流（:8085）` 与 `## A2A / AG-UI 协议分工` 已经完整记录接口、命令与配置，本次不重复这些细节。
- `graph-v1.0` 的事实来源：规格 `openspec/specs/graph-requirement-workflow`、`graph-workflow-viewer`、`console-requirement-write-path`、`a2a-agent-interop`；实现 `RequirementApprovalGraph`、`ApprovalWorkflowService`、`A2aRequirementAnalysisDelegator`、`A2aRuntimeEndpoint`、`AgentScopeDialogueRuntime`（`ReActAgent`）、`NodeToolPermissions`；归档变更 `openspec/changes/archive/2026-12-27-graph-orchestrates-agentscope`、`2026-12-27-wire-console-to-requirement-workflow`。
- 本次是纯文档变更（`.openspec.yaml` 置 `skip_specs: true`），不改代码、接口、配置、依赖；README 既有锚点链接写法为 `[「启动 → 后端各模型通道」](#后端各模型通道)`。
- 约束：不修改 README 既有章节的语义与顺序（仅插入新章节）；版本说明只做版本级摘要与索引，接口与配置细节指回既有章节；边界与 `## 尚未实现（按 P0 清单）` 保持一致。

## Goals / Non-Goals

**Goals:**

- 在 README 提供一份按版本汇总、能一眼确认 `graph-v1.0` 交付范围的说明。
- 每条能力描述都能在现有规格或源码中核对；与既有章节用链接衔接，避免事实复制。
- 明确版本边界，防止版本说明被读成「全部能力均已实现」。

**Non-Goals:**

- 不改 README 既有章节的内容与命令，不改任何代码、接口、配置与依赖。
- 不新增或修改 OpenSpec 能力规格（`skip_specs: true`）。
- 不新增独立版本文件（如 `CHANGELOG.md`），不引入版本说明的自动化校验脚本。
- 不声明未实现项（审计落库、脱敏可逆映射表、审批落库与消息通知）。

## Decisions

### D1：版本说明的落位与层级

- 在简介段之后、`## 模块结构` 之前新增 `## 版本说明` 章节，其下以 `### graph-v1.0` 表示版本条目。首个版本直接使用该标题，不建多余索引层。
- 理由：读者进入 README 后先确认当前版本交付范围，再进入模块、启动与接口细节；版本说明的层级与「## 模块结构」「## 关键配置」等同级，便于后续追加版本。
- 备选（否决）：放在文档末尾（读者需读完全文才发现版本说明）；独立 `CHANGELOG.md`（超出「在 README 中增加」范围且多一处维护入口）。

### D2：能力条目按交付维度组织并锚定事实

- 条目顺序固定为「Graph 工作流服务 → 需求提交 → 审批与驳回 → 节点对接 AgentScope（ReAct）→ 辅助完成节点任务 → 本版本不包含」，对应 proposal 描述的能力边界。
- 每条事实落到可核对对象：流程链路与中断点查 `RequirementApprovalGraph`；审批人校验、决策枚举、幂等口径查 `ApprovalWorkflowService`；委托分析与 `GetTask` 复用查 `A2aRequirementAnalysisDelegator`；`requirement_analysis` 技能与 `ReActAgent` 查 `A2aRuntimeEndpoint`、`AgentScopeDialogueRuntime`；受控工具查 `NodeToolPermissions`；只读视图与写入口开关查 `GraphViewerController`、`VITE_WORKFLOW_WRITE_PATH`。
- 理由：与本次变更的交付点对齐，避免按模块罗列而重复「模块结构」表已有内容。

### D3：摘要 + 锚点索引，不复制细节

- 版本说明只保留能力结论与关键标识；接口路径、curl、配置表等细节以锚点链接指回既有章节：`[需求审批 Graph 工作流（:8085）](#需求审批-graph-工作流8085)`、`[A2A / AG-UI 协议分工](#a2a--ag-ui-协议分工)`、`[尚未实现（按 P0 清单）](#尚未实现按-p0-清单)`。锚点按 GitHub 标题规则生成（小写、去标点、空格转连字符）。
- 理由：同一事实只维护一个权威位置，降低版本说明与既有章节漂移的概率，延续 README 既有锚点用法。
- 备选（否决）：把接口表格或配置摘要复制进版本说明，会产生双份事实而在后续迭代中先行漂移。

### D4：术语统一与边界诚实

- 术语沿用 README 既有写法：`AgentScope`、`ReActAgent`（不写 reactive）、`StateGraph`、`HITL`、`A2A 1.0`、`MCP`、`interruptBefore`、`workflowId`；流程阶段用 `submit`、`analyze`、`approval_opinion`、`persist` 等真实节点名。
- 明确「本版本不包含」三项并链接至「尚未实现（按 P0 清单）」，版本内相关变更记录指向 `openspec/changes/archive/` 的两个变更目录。
- 理由：满足「按实际项目情况详细描述、不虚构、不超前」的要求，避免读者把版本说明误读为完整能力清单。

### D5：以核对任务收口，不引入自动化校验

- 在 `tasks.md` 中固化两类验证：事实核对（逐条对照源码与规格）与交付验证（引用标题存在、`openspec validate --strict` 通过、`git diff -- README.md` 仅含新增、关键标识在仓库可检索）。
- 理由：纯文档变更不值得引入脚本或 CI 检查；项目既有先例（`2026-12-27-annotate-chat-stream-call-chain`）同样以核对清单代替自动校验。

## Risks / Trade-offs

- [后续能力变更后版本说明漂移] → 版本条目只保留摘要并链接既有章节；后续版本按同一结构追加由评审与 diff 把关。
- [锚点链接在非 GitHub 渲染器可能不跳转] → 链接文字保留完整章节标题，锚点不可解析时仍可按文字定位；验证时逐条检索被引用标题。
- [既有模块表写「四节点 `StateGraph`」，而实际为新建/评审两条链路] → 版本说明直接写出两条链路的完整节点顺序，不复用「四节点」概括，也不改动既有模块表。
- [未实现项被误读为已实现] → 设置显式「本版本不包含」条目并链接到「尚未实现（按 P0 清单）」。

## Migration Plan

不涉及部署、配置或数据迁移。回滚方式：删除 `README.md` 中新增的 `## 版本说明` 章节即可恢复原状（或 `git checkout -- README.md`）。

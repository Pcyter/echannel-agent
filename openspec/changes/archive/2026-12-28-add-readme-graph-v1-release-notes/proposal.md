# Proposal: 在 README 增加 graph-v1.0 版本说明

## Why

README 目前按「模块结构 / 启动 / 接口 / 能力细节」组织，能把每个子系统讲清楚，但缺少一份**按版本汇总**的说明：读者无法一眼确认 `graph-v1.0` 这个版本究竟交付了哪些能力（graph 工作流、需求提交/审批/驳回、节点经 A2A 对接 AgentScope 的 ReAct 分析），只能从零散章节自行拼凑。补一份与当前实现对齐的版本说明，可作为发布、验收与后续版本对比的统一入口。

## What Changes

- 在 `README.md` 新增「版本说明」章节，收录 `graph-v1.0` 版本条目；位置放在简介之后、模块结构之前，让读者先确认版本交付范围再进入运行细节。
- 版本说明按**实际项目能力**描述，不虚构、不超前：
  - **Graph 工作流**：`echannel-agent-graph`（:8085）以 Spring AI Alibaba Graph Core `StateGraph` 承载确定性需求审批流程，提交与评审两条链路由 `interruptBefore` 在落库前人工中断，文件检查点 + `workflowId` 幂等，服务重启可恢复。
  - **需求提交**：校验必填字段，缺失返回待补充字段且不创建流程记录；新建需显式指定审批人并随快照持久化；既有需求评审按 `mode=existing` 走预检与版本乐观锁。
  - **审批与驳回**：中断点支持 `APPROVE` / `MODIFY` / `REJECT`；驳回必须填写意见、不写入需求记录；决策须校验调用方身份与快照登记审批人一致，否则拒绝且零写入。
  - **节点对接 AgentScope 实现 ReAct**：`analyze` 与 `review_precheck` 节点经 A2A 1.0 按 runtime AgentCard 的 `requirement_analysis` 技能委托独立问答服务；runtime 由 AgentScope `ReActAgent` 完成多轮「理解—决策—执行—复核」的只读分析，返回结构化分析结论（摘要、风险点、建议、任务标识）写入流程状态，供审批意见节点使用。委托不携带写授权，失败时进入可读失败态并保留任务标识，可回退本地只读查询。
  - **辅助完成节点任务**：MCP 工具面（只读查询、审批意见写入、幂等落库）按节点最小化许可；流程视图只读展示结构图与执行轨迹（含分析摘要），控制台写入口经工作流中断确认后写入。
  - 明确列出该版本**未包含**的边界项（审计落库、脱敏可逆映射表、审批落库与消息通知），避免版本说明被读成「全部已实现」。
- 与现有章节不重复：版本说明只做能力索引与版本级摘要，接口路径、命令、配置细节通过链接指回既有章节（`## 需求审批 Graph 工作流（:8085）`、`## A2A / AG-UI 协议分工` 等）。
- 非 **BREAKING**：不修改 README 既有章节的语义与命令，不修改任何代码、接口、配置或依赖。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

无。本次为纯文档变更，不改变任何系统行为，`.openspec.yaml` 置 `skip_specs: true`。

## Impact

- **文档**：仅 `README.md` 新增一个「版本说明」章节（含 `graph-v1.0` 条目）。
- **代码 / 接口 / 配置 / 数据**：无变更。
- **依赖**：无新增。
- **格式校验**：`openspec validate --strict` 可通过（`skip_specs: true`）。

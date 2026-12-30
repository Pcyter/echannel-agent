# Proposal: 在 README 增加 agentscope + graph v1.1 版本说明

## Why

README 的「版本说明」目前只有 `graph-v1.0` 一条，只覆盖 Graph 需求审批一条链。自那之后仓库已经交付了一大批对话侧与治理侧能力（AgentScope 对话底座、思考过程、对话历史、运维台、需求结果大模型分解、统一启动报告、内存态人工审批下线、模块 9→7 归并等），但这些能力散落在「接口 / 对话流式调用链 / 关键配置」各章节里，读者无法一眼确认**当前整体交付到什么程度**。

需要一条以「AgentScope 对话 + Graph 工作流」合并视角的版本条目，作为发布、验收与后续版本对比的统一入口，并把 V1.0 之后新增的交付显式记进去。

## What Changes

- 在 `README.md` 的 `## 版本说明` 章节内、`### graph-v1.0` 之后新增 `### agentscope + graph v1.1` 条目（版本名称按用户口述保留字面 `agentscope + graph`，版本号 `v1.1`）。
- 条目按**当前实现**汇总六块能力，只做能力索引与版本级摘要，细节链接回既有章节，不复制接口/命令/配置表：
  - **AgentScope 对话底座**：`AgentScopeDialogueRuntime` 以 `ReActAgent` 承载多轮「理解—决策—执行—复核」，模型经 `AgentScopeModelAdapter` 回到 `GuardedModelGateway`，4 个需求工具经 `AuthorizingAgentTool` 默认拒绝 + 本轮白名单，写操作唯一出口为 `RdmpClient`；`agent.runtime.mode=embedded|a2a` 决定运行时归属。
  - **思考过程与响应可追溯**：SSE `thinking` / `result` / `error` 三类帧，阶段 `UNDERSTAND`/`PLAN`/`ACT`/`OBSERVE`/`ANSWER`，最多 5 条用户可理解的动作摘要，不返回思维链、系统提示词、内部工具名；响应增可选 `status`/`steps`/`clarification`，旧客户端不受影响；仅在零 `thinking` 帧的连接失败时回退同步 `/chat`。
  - **对话历史与控制台**：历史 7 天保留、每用户 50 会话、每会话 50 轮、列表摘要 60 字，按 `X-User-Id` 隔离；本轮新增「每次进入 AI 助手新建会话」与「运维台只读视图」（运行摘要 + 工具清单，接口不可达时如实降级）；需求查询结果经大模型分解为子任务/验收标准/风险/影响范围并以 Markdown 渲染，模型不可靠时退回原始查询结果。
  - **需求工具与数据面**：4 个对话工具（新建 / 查询 / 审批 / 驳回），写工具默认拒绝、审批人缺省取当前操作人；RDMP 需求管理（:8084）自有 MySQL，项目管理能力已下线（`t_req_project` 为可空历史遗留表）。
  - **Graph 需求审批（承接 graph-v1.0）**：一段摘要 + 指向 `### graph-v1.0` 条目，不重复其正文。
  - **互联、治理与可观测**：A2A 1.0 服务间委托（AgentCard / `SendMessage` / `GetTask`，委托异步化、连接/请求/轮询三段超时分离）；AG-UI 事件流为前端可选通道；五服务统一 `service.started` 启动报告（实际端口 + `costMs`）；关键节点留痕、`%mask` 脱敏、`traceId` 贯穿 MDC/响应头/模型出站；网关令牌桶（容量 10、补充 5/s，超限 429 / `code=4290`）；前端请求默认超时；`dev-standards` 三支编号（A 基线 / P 铁律 / B 技术选型边界）+ 版本与变更日志；后端模块 9→7 归并（config → common，model/tools → core，交互类型归 dto）。
- 显式写出**本版本不包含**：审计落库、脱敏可逆映射表、审批落库与消息通知；并声明两项**在途变更未计入本版本**（`convert-to-monolith` 单模块单进程、`adopt-harness-agent` 长期运行能力），避免版本说明被读成「已实现」。
- 非 **BREAKING**：只新增 README 段落，不改既有章节语义、命令、配置表，不改代码、接口、配置、依赖与数据。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

无。纯文档变更，`.openspec.yaml` 置 `skip_specs: true`。

## Impact

- **文档**：仅 `README.md` 的 `## 版本说明` 章节新增 `### agentscope + graph v1.1` 条目（约 25–40 行）。
- **代码 / 接口 / 配置 / 数据**：无变更。
- **依赖**：无新增。
- **校验**：`openspec validate add-readme-agentscope-graph-v1-1 --strict` 需通过（`skip_specs: true`）。

## Assumptions

- 版本条目名按用户口述保留字面 `agentscope + graph v1.1`，不改成 `agentscope-graph-v1.1`；若后续要统一成 kebab-case，只需改标题一行。
- 版本说明只记录**已交付并已归档**的能力；两项在飞变更（`convert-to-monolith`、`adopt-harness-agent`）写作「未计入」，等各自落地后再以 v1.2 形式追加。

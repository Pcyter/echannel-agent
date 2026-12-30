# Design

## Context

`README.md` 的 `## 版本说明` 章节（第 7–22 行）目前只有 `### graph-v1.0` 一条，讲的是 Graph 需求审批链。该章节的既有写法已经形成惯例，本次沿用：

- 位置：`## 版本说明` 在简介之后、`## 模块结构` 之前；
- 结构：版本标题 → 若干能力要点（加粗小标题）→ `**本版本不包含**` → 一段「细节见…章节 / 变更记录见 archive」的索引句；
- 粒度：只做版本级摘要与能力索引，接口路径、命令、配置表不复制，靠锚点指回既有章节。

`graph-v1.0` 之后仓库已交付并归档的变更（`openspec/changes/archive/`，git 提交见 12-28 至 12-29）包括：五服务统一启动报告、模块 9→7 归并、A2A 委托异步化与超时拆分、内存态人工审批下线、运维台只读视图、每次进入 AI 助手新建会话、需求查询结果大模型分解、文档路径普查校正。对话侧（AgentScope 运行时、SSE 思考过程、对话历史、授权闸门）在 V1.0 里完全没有版本级说明。

## Goals / Non-Goals

**Goals:**

- 给出一份「AgentScope 对话 + Graph 工作流」合并视角的当前整体交付说明，读者不看零散章节也能确认版本范围。
- 每条断言都能在代码/规格/配置/git 提交里找到出处（见下表），不写未实现能力。
- 版本之间可对比：`graph-v1.0` 与 `agentscope + graph v1.1` 并列，后续 v1.2 按同一结构追加。

**Non-Goals:**

- 不改 `graph-v1.0` 条目正文（只在其后插入新条目）。
- 不改任何代码、接口、配置、依赖、数据库；不改既有章节的命令与配置表。
- 不为 README 建独立的版本文件或 CHANGELOG.md（沿用现有「版本说明」章节惯例）。
- 不把两项在飞变更（`convert-to-monolith`、`adopt-harness-agent`）写成已交付能力。

## Decisions

### D1：条目名保留字面 `agentscope + graph v1.1`

标题写作 `### agentscope + graph v1.1`，与用户口述一致；不加连字符改写为 `agentscope-graph-v1.1`。

- 理由：用户明确给了「版本名称 agentscope + graph、版本号 V1.1」，版本名里的 `+` 表达的是「两条链合并」的语义，改成连字符会丢掉这层意思。
- 替代方案：`agentscope-graph-v1.1`（与 `graph-v1.0` 的 kebab-case 一致）。否决原因：与用户给定的名称不符；若后续要统一，改标题一行即可。
- 影响：锚点变为 `#agentscope--graph-v11`（空格与 `+` 被移除后出现双连字符），本次条目内不自引用该锚点，避免锚点不可靠。

### D2：内容粒度＝能力索引，不复制细节

每条要点只写「做了什么 + 关键口径」，路径、命令、配置项一律靠锚点指回 `## 接口`、`### 思考过程展示（SSE）`、`## 关键配置`、`## 需求审批 Graph 工作流（:8085）`、`## A2A / AG-UI 协议分工` 等既有章节。

- 理由：README 已有 400 余行细节，版本说明再复制一遍必然与后续改动漂移（`2026-12-29-audit-spec-doc-paths` 正是为修口径漂移而建）。
- 替代方案：把版本说明写成独立 `docs/RELEASES.md`。否决原因：用户要求「在 readme 中进行说明」，且 V1.0 已在 README 里形成惯例。

### D3：只写已归档能力，在飞变更写作「未计入」

- 理由：`convert-to-monolith`（0/24）与 `adopt-harness-agent`（0/21）均无提交落地，写进版本说明会让读者以为单模块、HarnessAgent 已可用；而当前代码仍是 7 模块 5 进程、`ReActAgent`。
- 替代方案：完全不提在飞变更。否决原因：读者看到「7 模块」会误以为这就是终点，点明「有两项在途、下一版本再记」成本极低。
- 写法：放在 `**本版本不包含**` 一段内，与 P0 待实现项并列但分开表述（一为未实现功能，一为在途改造）。

### D4：逐条事实出处（写文档时按此核对，不只凭印象）

| 断言（写入 README 的点） | 出处 |
| --- | --- |
| `AgentScopeDialogueRuntime` `@Primary`、`ReActAgent` 承载多轮循环 | `README.md:389`；`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AgentScopeDialogueRuntime.java` |
| 模型经 `AgentScopeModelAdapter` → `GuardedModelGateway` 统一守门 | `README.md:393` |
| 4 个对话工具、`AuthorizingAgentTool` 默认拒绝 + 白名单、写出口 `RdmpClient` | `README.md:257`、`README.md:271`、`README.md:284`；`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/Requirement{Create,Query,Approve,Reject}Tool.java` |
| `agent.runtime.mode=embedded\|a2a` 决定运行时归属 | `README.md:277`；`echannel-agent-app/src/main/java/com/nxch/agent/app/controller/ChatTurnOrchestrator.java` |
| 模型五通道只作为 `RawModelGateway` 装配 | `README.md:126-132`、`README.md:167` |
| SSE `thinking`/`result`/`error` 三帧、五个阶段、15 秒心跳 | `README.md:212-218` |
| 过程最多 5 条摘要、不返回思维链/提示词/内部工具名 | `README.md:220` |
| 响应可选 `status`/`steps`/`clarification`，旧字段不变 | `README.md:396` |
| 仅零 `thinking` 帧失败才回退同步 | `README.md:222` |
| 历史 7 天 / 50 会话 / 50 轮 / 摘要 60 字、按 `X-User-Id` 隔离、Redis 不可用降级空列表 | `README.md:189-192`、`README.md:241`、`README.md:251` |
| 每次进入 AI 助手新建会话 | `openspec/changes/archive/2026-12-29-new-session-per-assistant-entry/`；提交 `a729d51`；`openspec/specs/chat-conversation-history/spec.md` |
| 运维台只读视图（运行摘要 + 工具清单，不可达如实降级） | `openspec/specs/ops-console-view/spec.md`；提交 `e4d2999`；`openspec/changes/archive/2026-12-29-add-ops-console-view/` |
| 需求查询结果大模型分解（子任务/验收标准/风险/影响范围）+ Markdown 渲染 + 降级退回原始结果 | `openspec/specs/requirement-result-decomposition/spec.md`；提交 `85c2d4f`；`openspec/changes/archive/2026-12-29-requirement-llm-decomposition/` |
| 未指定审批人时默认取当前操作人 | `README.md:316`；`openspec/specs/rdmp-dialogue-tool-calling/spec.md` |
| RDMP 自有 MySQL、项目管理下线、`t_req_project` 可空遗留 | `README.md:33`；`openspec/specs/rdmp-requirement-management/spec.md` |
| A2A 委托 `SendMessage` 即返 `working`、轮询取终态、三段超时分离 | `README.md:314`、`README.md:349`；`openspec/changes/archive/2026-12-28-fix-a2a-delegate-timeout-async/`；提交 `ad203a3` |
| AG-UI 为前端可选通道（`VITE_AGUI_ENABLED=true`） | `README.md:278`、`README.md:350`；`openspec/specs/agui-runtime-streaming/spec.md` |
| 五服务统一 `service.started`（实际端口 + `costMs`，可关） | `README.md:105-120`；`openspec/changes/archive/2026-12-28-unify-startup-report/`；提交 `8eb8b62` |
| 网关令牌桶仅拦 `/api/agent/**`，容量 10、补充 5/s，429 + `code=4290` | `echannel-agent-gateway/src/main/resources/application.yml:60-64`；`echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/filter/RateLimitFilter.java:53`；`spec.md:277`（FR-GW-06） |
| 前端请求默认超时 | `openspec/specs/web-request-timeout/spec.md` |
| `dev-standards` A/P/B 三支编号、版本号与变更日志 | `openspec/specs/dev-standards/spec.md:11`、`:104-116` |
| 后端模块 9→7（config→common，model/tools→core，交互类型归 `dto`） | 提交 `ff26de8`；`README.md:26-35` 模块表 7 行 |
| 内存态人工审批链路已下线 | `openspec/changes/archive/2026-12-29-remove-legacy-inmemory-approval/`；提交 `6eef9f7` |

### D5：待插入的 README 文本（apply 时按此粘贴）

```markdown
### agentscope + graph v1.1

`agentscope + graph v1.1` 把 AgentScope 对话底座与 Graph 需求审批合并成一个版本视图，汇总当前整体交付：

- **AgentScope 对话底座**：`AgentScopeDialogueRuntime`（`@Primary`）以 AgentScope `ReActAgent` 承载多轮「理解—决策—执行—复核」，模型经 `AgentScopeModelAdapter` 回到 `GuardedModelGateway` 统一守门；4 个需求工具经 `AuthorizingAgentTool` 默认拒绝 + 本轮白名单放行，写操作唯一出口为 `RdmpClient`；`agent.runtime.mode=embedded|a2a` 决定运行时归属（默认 `embedded` 进程内，`a2a` 转发 :8082）。五个模型通道只作为 `RawModelGateway` 装配，出网一律经守门。
- **思考过程与响应结构**：`POST /api/v1/chat/stream` 推送 `thinking`（`UNDERSTAND`/`PLAN`/`ACT`/`OBSERVE`/`ANSWER` + 耗时）、`result`、`error` 三类帧，过程最多 5 条用户可理解的动作摘要，不返回原始思维链、系统提示词、内部工具标识或敏感入参原文；响应增可选 `status`/`steps`/`clarification`，旧字段语义不变。仅在零 `thinking` 帧的连接失败时回退同步 `/chat`。
- **对话历史与控制台**：历史按 `X-User-Id` 隔离，保留 7 天、每用户 50 会话、每会话 50 轮、列表摘要 60 字，Redis 不可用时降级为空列表；每次进入 AI 助手新建会话；新增「运维台」只读视图，把运行摘要与工具清单变成可核对的页面事实，接口不可达时如实降级。需求查询结果经大模型分解为子任务 / 验收标准 / 风险 / 影响范围并以 Markdown 渲染，模型不可靠时退回原始查询结果。
- **需求工具与数据面**：对话侧 4 个需求工具（新建 / 查询 / 审批 / 驳回），写工具默认拒绝、被拒返回中文「需要授权」；未指定审批人时默认取当前操作人。RDMP 需求管理（:8084）自有 MySQL，项目管理能力已下线，`t_req_project` 为可空历史遗留表。
- **Graph 需求审批**：能力见 [graph-v1.0](#graph-v10)，本版本未改动其流程、HITL 中断与检查点口径。
- **互联、治理与可观测**：服务间 A2A 1.0（AgentCard / `SendMessage` / `GetTask`，`SendMessage` 登记后即返回 `working`、调用方轮询取终态，建连 / 单次请求 / 轮询总预算三段超时分离）；前端 AG-UI 事件流为可选通道（`VITE_AGUI_ENABLED=true`）。五个服务统一输出 `service.started` 启动报告（实际端口 + `costMs`，可用 `--agent.startup.report.enabled=false` 关闭）；关键业务节点留痕 + `%mask` 脱敏 + `traceId` 贯穿 MDC、响应头与模型出站；网关令牌桶只拦 `/api/agent/**`（容量 10、补充 5/s），超限 429 / `code=4290`；前端请求默认超时；`dev-standards` 按 A（阿里基线）/ P（本项目铁律）/ B（技术选型边界）三支编号，带版本号与变更日志。后端模块由 9 个归并为 7 个（config 并入 common，model/tools 并入 core，交互类型归位 `dto`），内存态人工审批链路已下线。
- **本版本不包含**：审计落库、脱敏可逆映射表、审批落库与消息通知（见[尚未实现（按 P0 清单）](#尚未实现按-p0-清单)）；两项在途变更未计入本版本——`convert-to-monolith`（单模块单进程、统一 `/api/v1/**`）与 `adopt-harness-agent`（HarnessAgent 工作区 / Plan Mode / 子 Agent / 沙箱 / 分布式状态）。

接口、命令与配置细节见[接口](#接口)、[思考过程展示（SSE）](#思考过程展示sse)、[关键配置](#关键配置)与[需求审批 Graph 工作流（:8085）](#需求审批-graph-工作流8085)；变更记录见 `openspec/changes/archive/` 下的 `2026-12-28-unify-startup-report`、`2026-12-29-add-ops-console-view`、`2026-12-29-requirement-llm-decomposition`、`2026-12-29-new-session-per-assistant-entry`、`2026-12-29-remove-legacy-inmemory-approval`。
```

## Risks / Trade-offs

- [版本说明与后续改动漂移] → 只写口径与能力名，不复制路径/命令/配置表；接口与配置一律靠锚点指回，drift 由被引用章节自身维护。
- [锚点失效] → 本次只引用 README 已有标题：`#graph-v10`（V1.0 条目自身）、`#尚未实现按-p0-清单`、`#需求审批-graph-工作流8085`（均已在现有 README 中被引用过，模式已验证）；新引入的 `#接口`、`#思考过程展示sse`、`#关键配置` 三个锚点在 apply 后需按 GitHub 规则复核，失败则退化为「见『X』章节」纯文本引用。
- [`+` 在标题里影响锚点与搜索] → 不做条目内自引用；对外沟通统一用「agentscope + graph v1.1」文字表述。
- [读者把在途变更当成已交付] → 在 `**本版本不包含**` 段落用「未计入本版本」明确表述，并点名两个 change 名，不写能力效果。
- [与 `graph-v1.0` 内容重复] → Graph 一段只写「见 graph-v1.0」，不重述四节点/HITL/检查点细节。

## Migration Plan

纯文档新增，无部署与数据迁移。回退方式：删除 `### agentscope + graph v1.1` 整段（`git checkout -- README.md` 即可回到当前状态）。

## Open Questions

- `agentscope + graph v1.1` 是否要长期作为「跨版本合并视图」保留，还是等 `convert-to-monolith` 落地后升级成 `v1.2` 并收拢为单一条目——留待后续版本决策，不影响本次落地。

# Proposal: 对话定位校准与友好文案（演示前止血）

## Why

当前 `/api/v1/chat` 的用户可见面把平台窄化成「排障助手」：系统提示写死「你是宁夏移动电渠的排障助手」四段式（`DefaultAgentRuntime.java:26`），模型未选工具时返回「结论：…；终止原因：模型未选择工具；思考轮次：1」模板（`RequirementDialogueRuntime.java:138-146,274-289`），前端引导是「分析最近 10 分钟认证失败的原因」与「默认拒绝；需配置真实模型通道」的开发口吻（`ChatPanel.vue:102,143,147`）。演示时用户第一句「你能做什么」就会撞上这些文案，与「电子渠道 Agent 能力底座（内网演示）」定位直接冲突。AgentScope 多轮运行时改造（`spec.md` §7）周期长，本变更先把可见面止血，作为它的前置。

## What Changes

- **身份与系统提示校准**：`DefaultAgentRuntime` 的 `SYSTEM_PROMPT` 改为「电子渠道 Agent 能力底座演示助手」，写清可做/不可做边界；保留「材料不足不编造、不臆测」的诚实原则，取消排障四段式（结论/证据/建议/置信度）硬模板。
- **无工具意图时自然回答**：`RequirementDialogueRuntime` 在模型返回 `tool=null` 且无待确认字段时，改为产出自然回答（走既有单轮运行时端口），不再返回「模型未选择工具」澄清模板；存在必填缺失时仍走定向澄清。此项不改变工具调用必须经模型 JSON 的前提，也不放宽任何授权。
- **用户可见文案去内部术语**：`ToolNotAllowed / 授权`、`ToolCallInvalid / 参数`、`X-User-Id`、`system-generated`、`rdmp_dialogue`、「思考轮次」等改为中文可读原因 + 下一步建议；生成字段改为「已帮你生成 {字段}：{值}（如不合适可以修改）」。
- **回复结构友好化**：结论先行，其后为依据/结果、下一步建议、需要你确认的信息（仅澄清时）、置信度说明（用文字解释，不只给枚举）；写操作明确「已执行：…」或「未执行：…」。
- **前端引导与授权说明**：`ChatPanel.vue` 与 `static/index.html` 的空状态改为能力定位说明 + 3 个示例（「你能做什么？」「查询需求列表」「帮我建一条需求」），placeholder 改为自然语言，工具授权区改为「允许助手执行以下修改（默认不勾选）」+ 中文动作名，`degradeReason` 只展示可读文本。
- **文档口径清理**：`README.md` 删除仓库中不存在的方案引用（`AgentScope-Java-落地方案-v2.0.md`、`P0-启动清单.md`）并同步定位表述；产品文档中 `.ai-collab` 任务卡语境改为产品化表述；`spec.md` 附录 A.2 第 12 条（`SummarizeLogTool:40` 疑似误改）经核对当前文件为正常日志摘要描述、工作区无该文件改动，删除该条假待办。
- **明确不变**：`POST /api/v1/chat` 的请求/响应字段不变（`status/steps/clarification` 等新契约留给后续 `agentscope-qa-runtime`）；守门、脱敏、L2 拦截、审计、工具目录白名单、WRITE `allowedTools` 显式授权、`memory`/`redis` 会话语义全部不动。
- **明确不包含**：`.claude/CLAUDE.md` 与 `.ai-collab/` 工程协作脚手架的整体移除（团队流程资产，另行决策）；`docs/AI协作治理框架-实施方案.md` 的归档动作。

## Capabilities

### New Capabilities

- `qa-conversation-copy`: 对话用户可见面的定位与文案契约——助手身份表述、禁用内部术语清单、回复结构与语气、空状态引导、工具授权说明、错误/降级的中文可读映射。

### Modified Capabilities

- `agent-dialogue-memory-reasoning`: 「缺失字段定向追问」与「回复可解释且用量真实」两条要求的文案口径改为面向用户表述；新增「无工具意图时自然回答、不落入澄清模板」的行为约束。
- `rdmp-dialogue-tool-calling`: 「模型不调用工具」场景由「低置信澄清回复」改为「自然回答且不做任何工具调用」，并明确该分流不得放宽工具白名单与写操作授权。

## Impact

- **后端 app**：`rdmp/RequirementDialogueRuntime.java`（执行/澄清/降级文案与自然回答分流）、`web/GlobalExceptionHandler.java`（未预期异常的用户文案）、`src/main/resources/static/index.html`。
- **后端 model**：`DefaultAgentRuntime.java`（系统提示与单轮自然回答）。
- **前端 web**：`src/components/ChatPanel.vue`（空状态、placeholder、授权区、降级原因展示）、`src/types.ts`（如需配合展示，仅加可选字段）。
- **测试**：`RequirementDialogueRuntimeTest`、`ChatControllerTest`、`DefaultAgentRuntimeTest`（新增）按新文案调整断言；新增「无工具意图 → 自然回答」与「澄清文案不含内部术语」用例。
- **文档**：`README.md`、`spec.md`（附录 A.2 第 12 条）、`docs/需求平台管理-功能需求文档.md`（`.ai-collab` 措辞）。
- **兼容性**：接口与字段零变更，旧客户端仅感知文案差异；不引入新依赖。
- **前置/后续**：不依赖 `remove-project-management` 收口；完成后由 `agentscope-qa-runtime` 承接多轮循环、`steps`/`status`/`clarification` 契约与运行时开关。

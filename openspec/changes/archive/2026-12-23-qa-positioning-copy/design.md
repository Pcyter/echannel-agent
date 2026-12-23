# Design

## Context

见 `proposal.md` 的 Why。约束来自现有代码与模块边界：

- `AgentRuntime` 是既有端口（`echannel-agent-core`），`@Primary` 实现为 `RequirementDialogueRuntime`（`echannel-agent-app`），降级实现为 `DefaultAgentRuntime`（`echannel-agent-model`）。依赖方向为 `app → {model, tools} → core`，`core` 不依赖上层。
- 所有 `/api/v1/chat` 请求先经 `LlmToolCallPlanner` 要求模型输出单个 JSON；`tool=null` 时运行时不调模型，直接拼模板文本。
- 用户可见文本分散在四处：单轮运行时的系统提示、运行时的 `executed()/clarified()/degraded()`、控制器异常映射、前端 `ChatPanel.vue` 与静态页 `index.html`。
- 前端 `ChatResponse` 类型固定 9 个字段，旧客户端只读 `text/evidence/confidence/usage/degraded`。

## Goals / Non-Goals

**Goals:**

- 用户可见面统一到「电子渠道 Agent 能力底座演示助手」口径，内部术语零暴露。
- 普通问答不再被工具 JSON 协议接管，同时保留"工具调用必经模型结构化输出"的前提。
- 提示词与文案集中管理，避免同一句话在 4 处各写一遍而漂移。
- 接口、授权、守门、会话语义零变更，可单独发布、可单独回滚。

**Non-Goals:**

- 不引入 `status`、`steps`、`clarification` 等新响应字段（留给 `agentscope-qa-runtime`）。
- 不做流式输出、不做步骤时间线与澄清卡片（同上）。
- 不引入 AgentScope 依赖，不改多轮循环结构。
- 不动 `.ai-collab/`、`.claude/CLAUDE.md`，不归档 `docs/AI协作治理框架-实施方案.md`。

## Decisions

**D1｜自然回答走「规划器可选 `answer` 字段」，单轮运行时作为兜底**

`LlmToolCallPlanner` 的 JSON 契约增加可选 `answer`：模型判定无需工具时，在 `tool=null` 的同时给出面向用户的回答文本（限 300 字）。运行时优先使用 `answer`；`answer` 缺失、为空或 JSON 解析失败时，委托 `DefaultAgentRuntime` 走一次单轮自然回答。

- 备选 A（控制器前置意图分类）：需要规则预判或额外一次模型调用，且规则化判断容易误伤「查询需求」这类短句。
- 备选 B（每次都二次调用单轮运行时）：最省改动，但最常问的「你能做什么」也要两次模型往返，演示延迟翻倍。
- 备选 C（只友好化澄清模板）：成本最低，但「你能做什么」仍答非所问，`AC-QA-01` 过不了。
- 取舍：B 作为 A/B/C 中的兜底路径保留（异常与 `mock` 通道），主路径选单次调用。

**D2｜提示词与文案集中到 core 层常量类**

新增 `com.nxch.agent.core.runtime.DialoguePersona`，集中放平台定位、可做/不可做边界、诚实原则、回答结构要求；`DefaultAgentRuntime` 与 `LlmToolCallPlanner` 都从它取，避免两套提示词各说各话。放在 `core` 是因为 `model` 与 `app` 都需要它，而 `core` 是公共底座。

- 备选：放 `AgentProperties` 配置项。好处是可改配置不重启；坏处是文案与代码版本脱钩、演示现场误配风险高。若后续需要运营调整，再升级为配置覆盖。

**D3｜内部原因到用户文案用映射表，不散落在 catch 块**

新增 `com.nxch.agent.app.dialogue.UserFacingText`，方法签名形如 `of(String internalReason, String traceId)`：输入 `ToolNotAllowed / 授权`、`RDMP code=1004`、`模型通道超时` 等内部标识，输出中文可读文案 + 下一步。运行时与异常处理器只传内部标识，原始标识写入日志与审计。

- 理由：现有 5 处 `degraded(...)` 各自拼字符串（`RequirementDialogueRuntime.java:104,106,156,158,167,181-183`），不集中就必然漂移，也让"禁用内部术语"无法用一条测试兜住。

**D4｜本轮不改响应契约，`degradeReason` 只升级口径**

`degradeReason` 字段保留，内容从内部标识改为中文可读原因；前端不再原样拼接技术细节。新字段一律留给下一变更，避免前端先改一次、再改一次。

- 代价：`steps` 到位时前端展示层还要改一次；评估为可接受的小成本，换取本变更可独立发布。

**D5｜文档清理只做「产品可见面」**

改 `README.md`（删悬空引用、同步定位）、`spec.md`（仅删附录 A.2 第 12 条假待办）、`docs/需求平台管理-功能需求文档.md`（`.ai-collab` 措辞产品化）。`.ai-collab/` 与 `CLAUDE.md` 是团队流程资产，不属本变更。

**D6｜测试断言随文案同步修改，并补两条新用例**

既有 `RequirementDialogueRuntimeTest`、`ChatControllerTest` 断言了「结论：」「思考轮次」等字样，必须同步改；新增「无工具意图 → 自然回答」「澄清文案不含内部术语」两条用例，后者以禁用词清单做断言，作为本变更的守门测试。

## Risks / Trade-offs

- [提示词放宽后模型仍可能输出 JSON 之外的杂文本] → `extractJsonObject` 已容忍前后说明文字；再叠加解析失败兜底到单轮回答。
- [`answer` 文本过长导致 JSON 截断（`OPTIONS` maxTokens=2048）] → 提示词限制 300 字，解析失败走兜底，不向用户抛错。
- [`mock` 通道（纯文本模型）在演示 profile 下无 JSON] → 解析失败即为兜底路径的触发条件，`local`/`mock` 下同样能给出自然回答；需在冒烟中显式覆盖。
- [文案改动使既有测试大面积报红，掩盖真实回归] → 先改断言再加用例，`mvn test` 必须全绿才算完成。
- [与未提交的 `spec.md` V2.0 草案冲突] → 只删附录 A.2 第 12 条，其余不动；草案中 §7/§8 的落地仍由后续变更承接。
- [一次请求两次模型调用的兜底路径被误当作常态] → 兜底触发时记 WARN 日志，便于观察触发频率。

## Migration Plan

无数据迁移、无接口变更、无配置变更。发布即生效；回滚为回退提交。演示前验证顺序：`local`（mock）→ `newland` 各跑一轮「你能做什么」「帮我建一条需求」「查询需求」，确认无内部术语、无模板措辞。

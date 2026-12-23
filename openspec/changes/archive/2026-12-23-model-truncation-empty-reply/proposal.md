# Proposal

## Why

对话连续两次返回无法行动的兜底句「本次操作未能完成，请稍后重试或换个说法。」（追踪号 `df8d3ab9-f116-4939-8026-69caaa17e88f`、`88a2e7d0-d4ca-446e-ad72-354b3312c75f`），用户据此提出的「本周交付任务 PPT 汇报计划」与「把计划创建成需求（责任人张三）」都没有得到任何结果，写操作一次也没发生。

日志与实测一致指向模型通道：两条请求的审计记录输出 token 恰好等于 1024（`ModelOptions.defaults()` 的硬编码上限），随后 `对话降级 reason=空回答`。直连 newland 通道复现——`max_tokens=1024` 时返回 `stop_reason=max_tokens`，思维链块独占全部预算、`text` 块长度为 0；把上限放到 2048 以上，同一句话即可正常产出千字回答。而链路上既没有读 `stop_reason`，也没有把空内容当作异常：空串被包成空文本块，运行时按「空回答」降级，文案层又没有对应分支，最终落在兜底句上。

这个缺陷对使用该通道的所有对话入口都成立（不止本次两条），且表现与「模型服务故障」无法区分，排障只能靠人工翻审计日志。

## What Changes

- **输出上限可配置**：模型调用不再统一使用硬编码 1024；按通道可配置，newland 通道默认放大到 4096（实测该模型单次回答思维链+正文约 1500–1700 tokens，4096 留有余量）。
- **截断识别与有界重试**：newland 通道读取 `stop_reason`，`max_tokens` 判为输出截断，用更大预算自动重试一次；仍截断则抛出可识别的截断异常，不再以空内容冒充正常回答。
- **空回答不再静默**：适配器把「内容为空」标记为独立的结束原因而非 `stop`，通道层记录 `stop_reason`、内容块类型与用量，使空回答在日志中可定位。
- **降级文案补分支**：文案层新增「回答被长度截断」类可读原因与下一步建议，保留追踪号；不得再退化为「换个说法」这类用户无法行动的兜底句。
- 其他通道（mock / agnes / dashscope / ollama）的默认上限与行为保持不变，仅把取值来源从常量改为配置。

## Capabilities

### New Capabilities

- `model-channel-output-integrity`: 模型通道的输出完整性——输出上限可配置、截断可识别并有限重试、空内容/截断作为独立信号上报并可观测，禁止把空输出当作成功回答。

### Modified Capabilities

- `qa-conversation-copy`: 降级与错误提示新增「回答被长度截断」的可读原因、下一步建议与追踪号要求；明确禁止用无法行动的通用兜底句掩盖可诊断的失败原因。

## Impact

- 代码（`echannel-agent-model`）：`ModelOptions` 的默认上限与构造方式、`NewlandRawModelGateway` 的 `stop_reason` 处理与重试、新增截断异常类型、`ModelResponse` 的截断标记。
- 代码（`echannel-agent-app`）：`AgentScopeModelAdapter` 的取值与空内容结束原因、`AgentScopeDialogueRuntime` 的降级原因映射、`UserFacingText` 的截断分支与分类标签。
- 配置：`application-newland.yml` 新增上限项（缺省 4096），`NewlandRawModelGateway` 读取；配置缺省时按新默认值生效。
- 接口：`/api/v1/chat` 请求与响应契约不变；`usage` 字段仍反映真实调用，截断重试的两次用量累加计入。
- 测试：`NewlandRawModelGatewayTest` 增加 `stop_reason=max_tokens`、重试成功、重试仍截断三类用例；`UserFacingTextTest` 增加截断文案断言；`AgentScopeDialogueRuntimeTest` 增加空回答→截断原因的映射用例。
- 运维：改上限需重启进程（当前进程从 `target/classes` 启动，Windows 下需先停进程再编译）；无数据库结构变更。
- 文档：`spec.md` 中对话降级与模型通道相关描述、`README` 的 newland 配置说明同步。

## Apply 阶段追加（实施中发现）

端到端复测暴露两个只在实机才出现的问题，已在本变更内一并修复（详见 `design.md` D9/D10）：

- **重试撞上整轮 90 秒超时**：`AgentScopeDialogueRuntime` 原先把整轮 `block()` 写死 90 秒，而该通道单次实测 21~71 秒，重试必然超时，用户看到的是「模型服务不可用」而不是截断提示。改为可配置的 `agent.dialogue.timeout-seconds`（默认 180）。
- **重试没有时间预算**：首次调用被截断时可能已吃掉 40 秒以上（日志 `elapsedMs=42192`），再重试会把整轮拖爆。新增 `agent.model.newland.retry-budget-ms`（默认 90000），超预算不再重试，直接给可诊断的截断提示。
- 附带修正：截断降级时把异常携带的用量并入响应 `usage`，避免「确实调用过却报 0 用量」。

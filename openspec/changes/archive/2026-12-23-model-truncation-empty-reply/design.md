# Design

## Context

调用链（均为现有代码）：

```
ChatController.chat (:60)
  → AgentScopeDialogueRuntime.invoke (:84)
    → AgentScopeModelAdapter.doStream (:53)         // extends ChatModelBase
      → GuardedModelGateway.chat                    // 守门 + 审计，不动
        → NewlandRawModelGateway.chat (:62)         // POST {base}/v1/messages
```

关键现状约束：

- `AgentScopeModelAdapter:55` 固定传 `ModelOptions.defaults()`，`ModelOptions:6` 把上限硬编码为 `1024`；`application-newland.yml` 无覆盖项。
- `NewlandRawModelGateway` 只按 `type=="text"` 拼接内容（`:108-124`），**从不读 `stop_reason`**，空结果照样 `ModelResponse.ok("")`（`:97-100`）。
- `AgentScopeModelAdapter.toChatResponse:116-127` 把空内容包成空 `TextBlock`，`finishReason` 仍为 `stop`。
- `AgentScopeDialogueRuntime:138-141` 在「无工具执行 + 无待确认 + 无文本」时按 `空回答` 降级；`UserFacingText.classify` 没有该分支，落到兜底句（`:164`）。
- 该通道的模型必然先输出 `thinking` 块：实测 `max_tokens=1024` 时 thinking 1808 字符吃满预算、text 块为 0 字符；`max_tokens=2048/4096` 时同一提问得到 1000+ 字回答（输出 1575/1734 tokens）。

约束：守门与审计在 `GuardedModelGateway`，本次不改；`/api/v1/chat` 契约不改；`thinking` 内容永远不进用户可见文本。

## Goals / Non-Goals

**Goals:**

- 对话路径的输出上限来自配置，newland 通道默认 4096；
- 截断与空内容成为**可识别的失败**，截断时在网关内自动重试一次；
- 失败可在日志中定位（停止原因/块类型/用量/追踪号），用户看到可行动提示；
- 用量按实际调用累加，不被重试掩盖。

**Non-Goals:**

- 不改 `/api/v1/chat` 请求/响应结构，不改守门规则、工具协议、授权模型；
- 不改其他通道（mock/agnes/dashscope/ollama）的默认上限与行为；
- 不把 `thinking` 内容作为兜底回答展示；
- 不改流式输出、不做提示词层面的"少想一点"调优。

## Decisions

### D1 上限由调用方配置，网关不做隐式放大

在 `AgentProperties.Model` 增加 `maxTokens`（默认 1024），`application-newland.yml` 设 `agent.model.max-tokens: 4096`；`AgentScopeDialogueRuntime` 构造适配器时把该值传入，适配器用 `new ModelOptions(maxTokens, 0.2)` 取代 `ModelOptions.defaults()`。

- 理由：上限是"这次调用打算产出多少"的意图，属于调用方；网关若内置下限，会顺带改掉 `/admin/model/ping`（显式 16 tokens 的探活）语义，也会让四个通道出现隐式行为差异。
- 备选：网关内 `Math.max(options.maxTokens(), floor)` —— 被否决，理由同上。
- 备选：直接改 `ModelOptions.defaults()` 为 4096 —— 被否决，会同时放大 mock/agnes 等通道的默认值，超出本次范围。

### D2 截断识别放在通道层，用异常而非空串上报

`NewlandRawModelGateway` 读 `stop_reason`；新增 `ModelOutputIncompleteException extends ModelInvocationException`，携带 `Reason { TRUNCATED, EMPTY }`、`stopReason`、内容块类型摘要与本次用量。

- 理由：只有通道层看得到 `stop_reason` 与块类型；抛异常能让上层明确区分"调用失败"与"模型给了空答案"，并复用 `ModelInvocationException` 家族既有的错误路径（`GuardedModelGateway` 的 ERROR 审计、`AgentScopeDialogueRuntime` 的 catch）。
- 备选：给 `ModelResponse` 加 `truncated`/`finishReason` 字段 —— 被否决，需同步改四个通道与全部调用方，收益不抵改动面。

### D3 截断重试一次，上限一次到位

判定 `TRUNCATED` 且当前上限小于 `agent.model.newland.retry-max-tokens`（默认 8192）时，用该值重试一次；两次都截断则抛 `TRUNCATED`。用量把两次的 `input_tokens`/`output_tokens` 累加后返回或随异常带出。

- 理由：实测 1575–1734 tokens 即可完整回答，一次放大到 8192 足够；单次重试能把最坏延迟与费用限制在可预期范围（本地实测单次 17–18s）。
- 备选：指数退避多轮重试 —— 被否决，延迟与费用不可控，且无证据表明多次重试能改善。

### D4 空内容双保险

`stop_reason=end_turn` 但拼接文本为空 → 抛 `EMPTY`；`AgentScopeModelAdapter.toChatResponse` 在内容为空时把 `finishReason` 标为 `empty` 并留一条 WARN，作为其他通道（可能返回空串）的兜底观测，不改变其返回值结构。

- 理由：本次缺陷的直接触发点是 newland，但"空串被当正常回答"是跨通道的共性风险，适配器侧要留痕。

### D5 运行时把不完整输出映射为可分类的降级原因

`AgentScopeDialogueRuntime.invoke` 在通用 `RuntimeException` 之前增加 `catch (ModelOutputIncompleteException)`，映射为 `degradeWithUserText(taskId, "输出截断 / ModelOutputIncomplete")`；保留现有 `空回答` 分支作为兜底，但该原因必须在文案层登记（D6）。

- 理由：文案层按关键词分类，键名必须可命中；把截断与"通道异常"分开，用户才不会被告知"模型服务不可用"。

### D6 文案层登记截断原因并改写兜底句

`UserFacingText`：

- `classify` 增加 `截断|Truncated|空回答` 分支 → 说明"回答因长度限制没能完整生成"，给出"把要求拆小/一次只办一件事"的下一步，附"本次未执行任何写入"与追踪号；
- `category` 增加"回答被截断"标签；
- 兜底句从"本次操作未能完成，请稍后重试或换个说法。"改为"本次没能完成（原因未归类），可以把请求拆小一些重试，并把追踪号发给我们排查。"——保留兜底，但不再是无法行动的句子。

### D7 可观测性与审计

通道层在截断/空内容时输出一条 WARN：`provider/model/attempt/stopReason/blockTypes/inputTokens/outputTokens`，不落用户原文；与 `TraceContext.traceIdOr("-")` 关联。审计仍由 `GuardedModelGateway` 记录，重试会留下两条 ALLOW 记录——这是期望行为，便于核算真实调用次数。

### D8 配置项与缺省值

`AgentProperties.Model.maxTokens`（默认 1024）、`AgentProperties.Model.Newland.retryMaxTokens`（默认 8192）；`application-newland.yml` 显式写 `agent.model.max-tokens: 4096` 与 `agent.model.newland.retry-max-tokens: 8192`。缺省时其他 profile 行为与今天完全一致。

### D9 单轮整体超时改为可配置（apply 阶段补充）

`AgentScopeDialogueRuntime` 原先把整轮 `block()` 写死 90 秒。实测该通道：2048 上限 ≈ 24s、4096 ≈ 21s、8192 ≈ 71s；实机（系统提示更长 + ReAct 可能多轮调模型）在 17:21 的一次请求里出现了 `Timeout on blocking read for 90000000000 NANOSECONDS`，降级为「模型服务不可用」——**本变更引入的重试反而被 90 秒整轮超时打断**。因此：

- `AgentProperties.Dialogue.timeoutSeconds`（默认 180，收敛到 `[30,600]`，`effectiveTimeoutSeconds()`），`application-newland.yml` 写 `agent.dialogue.timeout-seconds: 180`；
- 运行时用 `Duration.ofSeconds(properties.getDialogue().effectiveTimeoutSeconds())` 替换常量 `TIMEOUT`。
- 理由：思维链通道单次就 20~70 秒，整轮还可能多次调用；上限收敛避免误配成 0（立即超时）或无限等待。

### D10 重试受时间预算约束（apply 阶段补充）

`NewlandRawModelGateway` 增加 `agent.model.newland.retry-budget-ms`（默认 90000）：首次调用若被截断且**首次耗时已超过预算**，不再重试，直接抛 `TRUNCATED`。这样最坏情况是「可诊断的截断提示」，而不是整轮超时变成「模型服务不可用」。实测证据：`截断后重试 elapsedMs=42192`，即首次就吃掉 42 秒，继续用 8192 重试必然撞上整轮超时。

### 实施记录：降级时也要记用量

`degradeIncomplete` 原先直接丢弃异常里携带的用量，导致截断时响应 `completionTokens=0`（与「用量反映真实调用」冲突）。改为把异常的 `inputTokens/outputTokens` 与适配器累计量相加后写进 `Usage`；实测截断响应 `pt=705 ct=1024 model=newland`。

## Risks / Trade-offs

- [4096 仍不足以支撑更长的回答] → 已实测 1575–1734 tokens 成功；上限是配置项，可随提示词增长调整；即使仍截断，用户拿到的是可操作提示而非静默空答。
- [重试使单轮耗时与费用上升] → 仅截断时重试一次；审计两条记录可核算成本；本地实测单次 21~71s，且重试受 `retry-budget-ms` 与整轮 180s 双重约束（D9/D10）。
- [8192 也可能被截断] → 实测该通道在 8192 下仍可能 `stop=max_tokens`（输出 8192、正文 2.2 万字符仍未完），此时按规格上报截断给可操作提示，属于预期失败路径而非缺陷。
- [`thinking` 块永不外露] → 保持丢弃策略，避免泄露推理内容；代价是无法用思考内容兜底，只能重试或报错——这正是本设计选择的方向。
- [构造函数变更影响既有测试] → `NewlandRawModelGateway` 增加重试上限参数，`NewlandRawModelGatewayTest` 的四处构造需同步调整并补三类用例。
- [改上限需重启进程] → 进程从 `echannel-agent-app\target\classes` 启动，Windows 下需先停进程再编译，纳入迁移步骤。

## Migration Plan

1. 停 8081 进程 → `mvn -q -DskipTests package`（或 IDE 重建）→ 以 `--spring.profiles.active=newland` 重启。
2. 冒烟：同一句「完成本周开发需求的交付任务报告计划，本周五，形式ppt汇报」应得到正常计划文本；审计记录的输出 token 不再恒为 1024。
3. 回归：授权后「把计划创建成需求（责任人张三）」应真正调用 `rdmp_requirement_create` 并返回需求编号。
4. 回滚：把 `agent.model.max-tokens` 回退为 1024 即回到旧上限行为（截断识别仍在，不会静默空答）；彻底回退则回退本次提交。

## Open Questions

- `DefaultAgentRuntime`（当前非 `/chat` 主路径）是否也接同一上限配置？属后续一致性清理，不影响本次规格与任务拆分。

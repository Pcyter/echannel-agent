# Tasks

## 1. 输出上限可配置

- [x] 1.1 在 `AgentProperties.Model` 增加 `maxTokens`（默认 1024）、在 `Nested Newland` 增加 `retryMaxTokens`（默认 8192），并在 `application-newland.yml` 写入 `agent.model.max-tokens: 4096` 与 `agent.model.newland.retry-max-tokens: 8192`；验证：`AgentPropertiesTest`（或新增用例）绑定 newland profile 后读到 4096/8192，缺省 profile 仍为 1024。
- [x] 1.2 `AgentScopeDialogueRuntime` 构造 `AgentScopeModelAdapter` 时传入 `properties.getModel().getMaxTokens()`，适配器以 `new ModelOptions(maxTokens, 0.2)` 取代 `ModelOptions.defaults()`；验证：单测断言适配器发出的 `max_tokens` 等于配置值，且 `AdminController.ping` 仍发 16。
- [x] 1.3 在 `README` 的 newland 通道说明中补两条配置项与重启要求；验证：按 README 步骤在新环境设置配置项后启动，日志/请求体中的上限与配置一致。

## 2. 截断与空内容可识别

- [x] 2.1 新增 `ModelOutputIncompleteException`（继承 `ModelInvocationException`，带 `Reason {TRUNCATED, EMPTY}`、`stopReason`、块类型摘要、输入/输出用量）；验证：单测断言 `getProvider()`、`getReason()`、用量可读，且被 `catch (ModelInvocationException)` 捕获。
- [x] 2.2 `NewlandRawModelGateway` 解析 `stop_reason` 与内容块类型：`max_tokens` 判 `TRUNCATED`，`end_turn` 但拼接文本为空判 `EMPTY`；验证：`NewlandRawModelGatewayTest` 新增两例，分别断言抛出对应 `Reason`。
- [x] 2.3 实现单次重试：`TRUNCATED` 且当前上限小于 `retryMaxTokens` 时用该值重试一次，成功则返回（用量为两次之和），两次都截断则抛 `TRUNCATED`；验证：`NewlandRawModelGatewayTest` 用本地 `HttpServer` 先回 1024 截断再回正常，断言返回内容与 `completionTokens` 为累加值；另一例两次都截断，断言抛出且请求次数为 2。
- [x] 2.4 截断/空内容时输出一条 WARN，记录 `provider/model/attempt/stopReason/blockTypes/inputTokens/outputTokens` 与追踪号，不写用户原文；验证：单测或日志断言该行字段齐全，且不含请求正文片段。
- [x] 2.5 `AgentScopeModelAdapter.toChatResponse` 在内容为空时把 `finishReason` 标为 `empty` 并留 WARN；验证：单测断言空内容的 `ChatResponse.getFinishReason()` 为 `empty`，非空内容仍为 `stop`/`tool_calls`。
- [x] 2.6 （apply 补充）重试加时间预算 `agent.model.newland.retry-budget-ms`（默认 90000）：首次调用耗时超过预算即不再重试、直接判 `TRUNCATED`；验证：`NewlandRawModelGatewayTest.slowFirstAttemptSkipsRetryToProtectTurnTimeout`（服务端延迟 80ms + 预算 10ms，断言只调用 1 次且抛 `TRUNCATED`）。

## 3. 运行时映射与用户文案

- [x] 3.1 `AgentScopeDialogueRuntime.invoke` 在通用 `RuntimeException` 之前 `catch (ModelOutputIncompleteException)`，映射为 `degradeWithUserText(taskId, "输出截断 / ModelOutputIncomplete")`；验证：`AgentScopeDialogueRuntimeTest` 用抛该异常的假网关断言 `status=DEGRADED`、`degradeReason` 为「回答被截断」、文本含追踪号。
- [x] 3.2 `UserFacingText.classify` 增加 `截断|Truncated|空回答` 分支（说明被长度截断、给出拆分建议、保留「本次未执行任何写入」与追踪号），`category` 增加「回答被截断」；验证：`UserFacingTextTest` 新增用例断言关键词命中、不含英文内部标识。
- [x] 3.3 改写兜底句：不再只给「请稍后重试或换个说法」，改为说明未完成（原因未归类）+ 至少一条可执行下一步 + 保留追踪号；验证：`UserFacingTextTest` 对未登记原因断言文本含下一步与追踪号，且不等于旧兜底句。
- [x] 3.4 同步 `spec.md` 中对话降级与模型通道相关口径（截断原因、上限配置、重试一次、整轮超时、重试预算）；验证：`grep -n "空回答\|max-tokens\|截断" spec.md` 结果与实现一致，无残留「1024 固定上限」表述。
- [x] 3.5 （apply 补充）单轮整体超时改为可配置：`AgentProperties.Dialogue.timeoutSeconds`（默认 180，收敛 `[30,600]`）+ `application-newland.yml` 的 `agent.dialogue.timeout-seconds: 180`，运行时以配置值替换写死的 90 秒；验证：`AgentPropertiesBindingTest` 断言 180 与 `[30,600]` 收敛，实机长耗时请求不再出现 `Timeout on blocking read for 90000000000 NANOSECONDS`。

## 4. 端到端验证

- [x] 4.1 停 8081 进程、重新编译并以 `--spring.profiles.active=newland` 重启；验证：启动日志出现 newland profile，`GET /actuator/health` 为 UP。
- [x] 4.2 复测原始失败请求「完成本周开发需求的交付任务报告计划，本周五，形式ppt汇报」；验证：响应 `status=COMPLETED`、正文为可读计划，审计记录输出 token 不再恒为 1024。
- [x] 4.3 复测「把刚才的计划提交创建成需求，内容你分析后填写，责任人张三」（勾选新增需求授权）；验证：返回需求编号且 `rdmp_requirement_create` 被真实调用，上游可查到该需求。
- [x] 4.4 故障路径验证：临时把 `agent.model.max-tokens` 调回 1024 重启，重发 4.2 的请求；验证：提示为「回答被截断」类可操作文案（含下一步与追踪号），不出现「换个说法」兜底句，随后恢复 4096。

## Workflow follow-up

- 评审通过后归档该变更，并确认主规格 `model-channel-output-integrity` 与 `qa-conversation-copy` 已同步。

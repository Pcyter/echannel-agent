# Tasks

## 1. 配置与解构契约

- [x] 1.1 扩展 `AgentProperties` 增加 `Decomposition(enabled, maxItems, timeoutSeconds, maxTokens)` 及缺省归一，并在 `application.yml` 增加 `agent.decomposition.*` 默认配置（默认关闭）；运行 `AgentPropertiesBindingTest` 验证缺省值与自定义绑定
- [x] 1.2 定义解构结果契约（含 `items`、跨需求建议、真实用量与跳过原因）与 `RequirementDecompositionService` 类骨架；编写 DTO 序列化/反序列化单元测试验证字段完整且无内部标识

## 2. 大模型解构服务

- [x] 2.1 编写解构提示词资源：约定 JSON Schema（`summary`、`items[reqCode,title,objective,subtasks,acceptanceCriteria,risks,impactScope]`、`crossCutting[themes,dependencies,suggestedNextSteps]`）、禁止编造事实与执行指令；编写提示词与请求体构造单元测试
- [x] 2.2 实现受控模型调用：输入按 `maxItems` 与业务字段白名单收缩，经 `ModelGateway.chat` 发出并沿用 `TraceContext`，在受限线程池上按 `timeoutSeconds` 超时控制并在 worker 线程 set/clear 链路上下文；编写单元测试验证守门网关被调用、追踪号一致与超时按时返回
- [x] 2.3 实现 JSON 解析与事实校验：容忍代码围栏、按 `reqCode` 白名单与真实 `title` 过滤编造条目、全部无效视为失败；编写单元测试覆盖合法 JSON、编造条目、非法 JSON、空内容与 `[MOCK]` 文本
- [x] 2.4 实现降级收口：对 `ModelAccessDeniedException`、`ModelInvocationException`、截断、超时与解析失败返回 `skipped` 并记录含 traceId 的服务端诊断日志；编写单元测试验证不抛异常、不展示停止原因原文或异常类名

## 3. 对话运行时接入

- [x] 3.1 在 `AgentScopeDialogueRuntime.resolveAndReview` 的查询成功分支接入解构钩子，判定条件为「最后一次成功工具为查询、无写尝试、查询意图、非 A2A 分析模式、结果未截断且非空、开关开启」；编写运行时单元测试验证触发与空结果/写轮/分析轮/关闭开关的不触发
- [x] 3.2 实现混合回复拼装：在既有查询结论后追加 Markdown 结构化拆解（标题 + 需求表格 + 跨需求列表，模型侧仍按 JSON 生成与校验）、中文解读与「仅供参考」提示，解构失败时仅追加可读提示与追踪号且保持 `status=COMPLETED`；编写文案测试验证结论先行、无内部术语、阶段摘要不超过 20 汉字
- [x] 3.3 合并解构实际用量到 `AgentReply.usage()` 且不改变证据、动作、`steps`、`clarification` 既有口径；编写测试验证解构成功与跳过两种场景的用量均反映真实调用

## 4. 集成验证

- [x] 4.1 运行 `echannel-agent-runtime` 全量测试（`mvn -pl echannel-agent-runtime test`）并确认既有查询、授权、槽位与文案测试全部通过
- [x] 4.2 以真实模型通道配置做一次端到端人工验证：查询结果呈现合法 JSON + 中文解读、审计日志含 `model.chat` 且 traceId 连续、无任何需求写入；再以 `mock` 通道验证降级仅保留原始查询结论

## Workflow follow-up

- 评审通过后按 OpenSpec 流程归档该变更。

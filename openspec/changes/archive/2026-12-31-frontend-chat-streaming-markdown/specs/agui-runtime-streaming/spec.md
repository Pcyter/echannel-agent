# Spec Delta

## MODIFIED Requirements

### Requirement: 前端以 AG-UI 事件流消费一轮问答

系统 SHALL 通过 AG-UI 事件流承载一轮问答的运行开始、文本增量、思考进展、工具调用、运行结束与错误事件。助手最终正文 SHALL 在模型生成过程中以同一 `messageId` 的多个 `TEXT_MESSAGE_CONTENT` 帧按序增量推送，并以 `TEXT_MESSAGE_START` 开始、`TEXT_MESSAGE_END` 收口；`RUN_FINISHED` 携带的最终结果 SHALL 作为权威完整正文，客户端在终态时以其校准增量拼接。前端 SHALL 按事件语义渲染加载态、思考过程与渐进出现的 Markdown 正文，且最终回复结构与既有对话结果一致。当运行时无法提供逐片段增量（如整体降级、缓存回放）时，MAY 以单个 `TEXT_MESSAGE_CONTENT` 帧一次送达完整正文，但 MUST 仍满足同一 `messageId` 起止与终态对账。

#### Scenario: 多轮思考问答的流式展示

- **WHEN** 用户向独立问答服务提问并触发多轮工具调用
- **THEN** 前端依次收到运行开始、思考/工具事件与多个正文增量帧，思考过程逐条可见，正文随生成渐进展示，运行结束后展示最终回复与置信度、证据、澄清或降级提示

#### Scenario: 普通问答无工具调用

- **WHEN** 用户提出无需工具的常见问题
- **THEN** 前端收到运行开始、正文增量与运行结束事件，不展示空白思考过程条目

#### Scenario: 同一消息的增量帧边界完整

- **WHEN** 一轮回复包含多个文本片段
- **THEN** 这些片段共享同一 `messageId` 且按序位于对应的 `TEXT_MESSAGE_START` 与 `TEXT_MESSAGE_END` 之间，前端按序拼接为唯一一条助手回复，不产生多条气泡

#### Scenario: 降级或缓存回放允许单帧整段

- **WHEN** 本轮走降级回复或命中任务结果缓存而没有逐片段产出
- **THEN** 系统以单个 `TEXT_MESSAGE_CONTENT` 帧送达完整正文并正常结束，前端仍得到唯一完整回复

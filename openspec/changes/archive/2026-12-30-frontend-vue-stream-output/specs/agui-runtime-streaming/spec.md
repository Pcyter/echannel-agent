# Spec Delta

## MODIFIED Requirements

### Requirement: 前端以 AG-UI 事件流消费一轮问答

系统 SHALL 通过 AG-UI 事件流承载一轮问答的运行开始、文本增量、思考进展、工具调用、运行结束与错误事件；前端 SHALL 按事件语义消费并渲染后端实际推送的全部帧类型——`RUN_STARTED`、`REASONING_MESSAGE_START/CONTENT/END`、`CUSTOM`（阶段与序号）、`TOOL_CALL_START/END`、`TEXT_MESSAGE_START/CONTENT/END`、`RUN_FINISHED`、`RUN_ERROR`——逐帧更新加载态、思考过程与助手正文，并在运行结束后以最终结果帧或运行结束事件补齐最终回复结构与元信息，且最终回复结构与既有对话结果一致。`TEXT_MESSAGE_CONTENT` 的增量 SHALL 按到达顺序追加到同一条助手气泡，不重复拼接、不新开气泡；`CUSTOM` 的阶段与序号 SHALL 映射到思考过程条目展示，不写入正文。

#### Scenario: 多轮思考问答的流式展示

- **WHEN** 用户向独立问答服务提问并触发多轮工具调用
- **THEN** 前端依次收到运行开始、思考/工具事件与文本增量，思考过程逐条可见，运行结束后展示最终回复与置信度、证据、澄清或降级提示

#### Scenario: 普通问答无工具调用

- **WHEN** 用户提出无需工具的常见问题
- **THEN** 前端收到运行开始、文本与运行结束事件，不展示空白思考过程条目

#### Scenario: 文本增量逐帧呈现

- **WHEN** 后端在 `RUN_FINISHED` 之前连续推送多个 `TEXT_MESSAGE_CONTENT` 帧
- **THEN** 前端按帧顺序把每个 `delta` 追加到当前助手气泡，展示过程连续且无重复文本，运行结束时不再二次覆盖已展示正文

#### Scenario: 阶段自定义帧与工具调用帧有明确展示

- **WHEN** 后端推送 `CUSTOM`（`name=phase`，携带 `phase`/`seq`）与 `TOOL_CALL_START`/`TOOL_CALL_END` 帧
- **THEN** 前端用阶段序号与中文阶段信息更新思考过程或加载态，不把帧原文或工具内部标识拼入助手正文

### Requirement: 事件流只呈现用户可理解的阶段信息

服务端推送的思考与工具事件 SHALL 只含面向用户的中文摘要与顺序、耗时信息，MUST NOT 包含原始思维链、系统提示词、模型原始 JSON、工具入参敏感值、内部工具标识或异常类名；前端 SHALL 不把未知事件原文当作正文展示，并对仅用于生命周期同步的 `*_START`/`*_END` 帧不生成正文或空白阶段条目。

#### Scenario: 工具入参含敏感信息

- **WHEN** 一轮问答调用的工具入参含手机号或内部工具标识
- **THEN** 流式事件中只出现脱敏后的中文动作摘要，不出现手机号原文或工具内部标识

#### Scenario: 收到未知扩展事件

- **WHEN** 前端收到未识别的 AG-UI 自定义或原始事件
- **THEN** 前端忽略该事件并不将其文本拼入助手正文，最终回复仍完整可读

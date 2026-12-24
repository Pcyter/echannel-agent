# chat-response-traceability Specification

## Purpose

让对话响应把「这一轮做到哪一步」讲清楚：用结构化的阶段状态、步骤摘要和待确认信息替代让用户从大段文本里猜，同时保证旧客户端不读新字段也能正常工作。

## Requirements

### Requirement: 响应暴露本轮阶段状态

对话响应 SHALL 在 `status` 字段给出本轮所处阶段，取值限定为 `IN_PROGRESS`（仍在处理）、`NEEDS_CLARIFICATION`（等待用户补充）、`COMPLETED`（本轮已完成）、`DEGRADED`（未能完成并已降级）。该字段缺失时 SHALL 视为 `COMPLETED`。

#### Scenario: 需要补充信息

- **WHEN** 用户请求新建需求但未给出标题
- **THEN** 响应 `status` 为 `NEEDS_CLARIFICATION`，且 `clarification` 列出待确认字段

#### Scenario: 完成一次查询

- **WHEN** 用户请求查询需求且查询执行成功
- **THEN** 响应 `status` 为 `COMPLETED`，`degraded` 为 false

#### Scenario: 降级

- **WHEN** 模型通道不可用或上游平台失败
- **THEN** 响应 `status` 为 `DEGRADED`，`degraded` 为 true，且给出面向用户的降级原因

### Requirement: 步骤摘要只呈现用户可理解的动作

响应的 `steps` SHALL 是有序、简短（每条不超过 20 个汉字）的步骤摘要，按发生顺序描述本轮做过的事（如「理解你的需求」「查询需求列表」「需要确认需求标题」）；MUST NOT 出现内部工具标识、提示词片段、模型名、轮次变量名或异常类名。通过流式对话请求时，同一批步骤 SHALL 在发生时逐条作为阶段事件推送，并在最终结果事件中仍以 `steps` 完整返回；流式与同步两种通路产出的步骤口径 MUST 一致。

#### Scenario: 查询成功的步骤

- **WHEN** 授权后执行一次需求查询
- **THEN** `steps` 为「理解你的需求」「查询需求列表」这类中文动作描述，最多 5 条，不含工具内部命名

#### Scenario: 澄清时的步骤

- **WHEN** 本轮以追问结束
- **THEN** `steps` 末条说明在等用户确认哪一类信息，且不出现「思考轮次」「终止原因」等内部结构措辞

#### Scenario: 流式与同步步骤一致

- **WHEN** 同一输入分别经流式对话与同步 `/api/v1/chat` 完成，且发生相同的处理阶段
- **THEN** 流式逐条推送的阶段摘要与最终结果 `steps`、同步响应的 `steps` 逐项一致

#### Scenario: 流式阶段只含用户可读摘要

- **WHEN** 流式对话经历工具调用阶段
- **THEN** 推送的阶段摘要不超过 20 个汉字，不含内部工具标识、提示词片段或异常类名

### Requirement: 待确认信息结构化输出

响应在需要用户补充信息时 SHALL 在 `clarification` 中给出待确认字段的列表（字段中文名与用途）以及一句可直接照做的提示；不需要补充时该字段 SHALL 缺省或为空，不得返回占位内容。

#### Scenario: 缺少必填字段

- **WHEN** 用户只说「帮我建一条需求」
- **THEN** `clarification.fields` 含「需求标题」及其用途，`clarification.prompt` 为一句可直接照做的追问

#### Scenario: 无需补充

- **WHEN** 本轮为普通问答且没有缺失字段
- **THEN** 响应不含 `clarification` 内容

### Requirement: 新字段向后兼容

`/api/v1/chat` 的既有字段（`sessionId`、`taskId`、`text`、`evidence`、`confidence`、`actions`、`usage`、`degraded`、`degradeReason`）SHALL 保持名称与语义不变；`status`、`steps`、`clarification` 为新增可选字段，旧客户端忽略它们时行为不受影响，且缺少这些字段不得导致请求失败。

#### Scenario: 旧客户端只读原字段

- **WHEN** 客户端只解析 `text`、`evidence`、`confidence`、`actions`、`usage`、`degraded`
- **THEN** 响应结构不变，新字段存在与否都不影响解析

#### Scenario: 旧前端不传新参数

- **WHEN** 客户端请求体不含任何新字段相关参数
- **THEN** 接口正常返回，`status` 等新字段仍按本轮实际阶段填充

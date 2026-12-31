# Spec Delta

## MODIFIED Requirements

### Requirement: 思考过程与最终结果分事件送达

系统 SHALL 把思考进展事件、正文增量事件与最终结果事件分帧送达：正文增量帧 SHALL 在模型生成过程中按文本产出顺序逐段推送，仅承载助手最终正文的片段，MUST NOT 混入思维链、系统提示词、工具入参或内部标识；最终结果事件 SHALL 携带与同步 `/api/v1/chat` 一致的完整 `text`、`status`、`steps`、`clarification`、`confidence`、`evidence`、`actions`、`usage`、`degraded`、`degradeReason` 字段，并作为本轮正文的权威收口（客户端以其中 `text` 覆盖增量拼接结果）。最终结果事件到达 SHALL 标志本轮结束，之后不再产生本轮阶段帧或正文增量帧；正文增量帧到达顺序 MUST NOT 晚于对应的最终结果事件。

#### Scenario: 结果事件字段与同步接口一致

- **WHEN** 一次授权后的需求查询通过流式对话完成
- **THEN** 最终结果事件中的 `text`、`status`、`steps`、`usage` 与同一输入调用 `/api/v1/chat` 的语义一致，且 `text` 等于本轮正文的完整内容

#### Scenario: 正文随生成分段送达

- **WHEN** 模型为一次长回复产出多段正文
- **THEN** 客户端在最终结果事件到达前依次收到多个正文增量帧，顺序与模型产出顺序一致，拼接后与最终结果 `text` 语义等价

#### Scenario: 增量不外泄内部内容

- **WHEN** 生成过程中模型通道输出思维链、工具入参或内部标识
- **THEN** 正文增量帧只包含最终正文片段，不包含思维链原文、工具入参、配置键或异常类名

#### Scenario: 降级结束时仍送达结果事件

- **WHEN** 模型输出截断或写操作未授权导致降级
- **THEN** 系统先推送已发生的阶段事件（及降级前已产出的正文增量），再推送带可读降级原因与 traceId 的最终结果事件，不悬挂连接

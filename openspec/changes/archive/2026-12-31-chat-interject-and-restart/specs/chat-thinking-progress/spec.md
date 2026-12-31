# Spec Delta

## ADDED Requirements

### Requirement: 流式轮次支持插话状态帧与取消终态帧

在既有 `thinking`、`result`、`error` 三类 SSE 帧之外，系统 SHALL 支持 `interjection-accepted`、`interjection-applied` 与 `cancelled` 事件帧。`interjection-accepted` SHALL 携带服务端分配的插话序号与接收状态，`interjection-applied` SHALL 携带对应序号与合并检查点信息；`cancelled` SHALL 携带取消原因、追踪号、取消前进度摘要与是否已发生写操作的标志。一轮流式对话 SHALL 且仅以 `result`、`error`、`cancelled` 之一作为终态收口；终态之后 MUST NOT 再产生 `thinking`、正文增量或插话生效事件。

插话帧与取消帧同样 MUST NOT 包含原始思维链、系统提示词、内部工具标识、敏感入参原文、异常类名或堆栈；插话原文的展示与日志遵循既有脱敏与保密边界。

#### Scenario: 插话帧按序送达

- **WHEN** 一条插话被活动轮接收并在下一检查点合并
- **THEN** 客户端先收到带同一插话序号的 `interjection-accepted`，合并后收到 `interjection-applied`，两帧均不含内部工具名或未脱敏敏感值

#### Scenario: 用户取消以 cancelled 收口

- **WHEN** 活动轮被用户显式停止且尚未发送终态帧
- **THEN** 服务端发送一个 `cancelled` 帧后结束流，不再发送 `result` 或 `error`，其后到达的阶段事件被丢弃

#### Scenario: 取消与结果竞争时只有一个终态

- **WHEN** 取消请求到达时 `result` 帧已在发送队列中
- **THEN** 客户端最终只收到一个终态（`result` 或 `cancelled`），界面不出现「已完成」与「已停止」两种相互矛盾的状态

#### Scenario: 旧客户端忽略未知事件

- **WHEN** 未升级的客户端收到 `interjection-accepted` 或 `cancelled` 事件
- **THEN** 未知事件不破坏 SSE 解析；未收到 `result` 的旧客户端仍按既有断流/重试口径处理，同步 `/api/v1/chat` 契约不变

# Spec Delta

## ADDED Requirements

### Requirement: 单体内部调用的 A2A 契约等价性

单体内工作流分析委托与运行时调用 SHALL 可通过进程内适配完成，不依赖对端 HTTP 端口或独立进程；同时 SHALL 保持与 A2A 1.0 调用一致的技能发现、任务标识复用、任务状态、只读边界与失败可读语义。对外 A2A 1.0 端点与 AgentCard MUST 继续发布并经模块前缀可达。

#### Scenario: 进程内委托完成需求分析

- **WHEN** 单进程内需求分析节点发起委托且本机不存在独立运行时端口
- **THEN** 调用仍按运行时 AgentCard 的 `requirement_analysis` 技能产出结构化分析结论，生成确定性任务标识并支持按任务标识取回终态

#### Scenario: 进程内委托保持任务去重

- **WHEN** 同一流程实例在委托分析进行中或完成后重复发起分析
- **THEN** 复用同一任务标识的已存在任务或结果，不重复发起第二轮分析

#### Scenario: 进程内委托保持只读与授权边界

- **WHEN** 进程内委托执行需求分析且未携带写工具授权
- **THEN** 只读分析正常返回；任何写工具尝试被默认拒绝并返回需授权结果，不产生业务写入

#### Scenario: 委托禁用或产物异常仍诚实失败

- **WHEN** 委托能力被配置禁用、执行超时或返回无法按约定解析的分析产物
- **THEN** 工作流保留检查点与任务标识并返回可读中文失败提示，不伪造分析结论、不推进到人工审批中断点

#### Scenario: 对外 A2A 端点仍可达

- **WHEN** 客户端经 `/api/runtime/.well-known/agent-card.json` 与 `/api/graph/.well-known/agent-card.json` 读取 AgentCard，并按声明端点发起 A2A 请求
- **THEN** 端点真实存在并返回符合 A2A 1.0 的响应，不出现声明与实际不一致或静默 404

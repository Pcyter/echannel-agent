# Spec Delta

## REMOVED Requirements

### Requirement: AgentCard 发布与发现

**Reason**: 单体进程内不再存在跨服务互联，A2A AgentCard 端点已删除。
**Migration**: 进程内能力以 Spring Bean 契约直接注入，见 `monolith-in-process-collaboration`「进程内只读需求分析委托」。

### Requirement: 基于消息与任务的跨服务调用

**Reason**: A2A JSON-RPC、SendMessage 与 GetTask 轮询传输已移除。
**Migration**: 工作流委托改为同步进程内调用并复用确定性任务标识做幂等，见 `monolith-in-process-collaboration`「进程内只读需求分析委托」。

### Requirement: 跨进程人工中断与恢复

**Reason**: 不再存在跨进程任务状态传输，人工中断由工作流状态图与进程内快照承载。
**Migration**: 见 `monolith-in-process-collaboration`「进程内只读需求分析委托」与「进程内工作流数据面」。

### Requirement: 传输绑定与协议版本协商

**Reason**: A2A 传输绑定与协议版本协商随协议端点一并退役。
**Migration**: 无需迁移；内部调用为编译期类型契约，外部 HTTP 契约见 `monolith-unified-api`「统一路由命名空间」。

### Requirement: 跨服务上下文透传与安全边界

**Reason**: 跨服务 HTTP 边界消失，安全校验改为进程内跨域调用点的显式校验。
**Migration**: 见 `monolith-in-process-collaboration`「内部调用不降低安全边界」与 `ops-observability`「日志可串成一次业务全链」。

### Requirement: 调用失败可读且不污染本地状态

**Reason**: 超时、不可达、JSON-RPC 错误等传输失败分类随 HTTP 传输移除。
**Migration**: 模型超时与内部委托失败仍以可读中文提示与 `traceId` 呈现，流程保持可恢复，见 `monolith-in-process-collaboration`「进程内只读需求分析委托」与「进程内工作流数据面」。

### Requirement: AgentCard 声明的传输绑定与实际端点一致

**Reason**: AgentCard 已下线，不再发布传输绑定声明。
**Migration**: 无需迁移；对外端点以 `monolith-unified-api`「统一路由命名空间」为准。

### Requirement: 工作流委托分析采用只读边界与结构化产物

**Reason**: 只读委托由 A2A 消息边界改为进程内工具授权边界，产物不再随任务协议传输。
**Migration**: 见 `monolith-in-process-collaboration`「进程内只读需求分析委托」，空写授权与结构化产物语义保持不变。

### Requirement: 委托任务标识与流程实例确定性关联

**Reason**: 远端任务标识与快照关联改为进程内幂等键与快照关联。
**Migration**: 见 `monolith-in-process-collaboration`「进程内只读需求分析委托」。

### Requirement: 跨服务决策调用须校验调用方身份

**Reason**: A2A 决策入口已删除，审批决策由统一 `/api/v1/workflows/requirements/**` 与进程内服务校验。
**Migration**: 见 `monolith-in-process-collaboration`「进程内工作流数据面」，身份不匹配或缺失仍 MUST 拒绝。

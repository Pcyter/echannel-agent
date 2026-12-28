# Design

## Context

参见 `proposal.md` 的 Why。当前实现有三个耦合点：

1. `HttpJsonRpcA2aClient` 把连接超时与单次请求超时都设为 `delegateTimeoutMs`（默认 15000），且所有异常统一抛「暂不可达」，无法区分「慢」与「死」。
2. 运行时 `A2aRuntimeEndpoint.sendMessage` 同步执行完整 ReAct 轮次后再返回终态，委托调用方的 `GetTask` 轮询兜底实际不生效；单次 HTTP 请求超时直接决定业务成败。
3. 运行时 `A2aTaskStore.findCompleted` 只复用 `completed` / `input-required`，没有进行中任务登记与并发去重；Graph 侧 `existingTask` 的异常被静默吞掉。

约束：A2A 1.0 对外 JSON-RPC 契约、五进程与 `-Embedded` 拓扑、`agent.a2a.delegate-enabled=false` 回退路径、`data/a2a-tasks` 落盘字段结构均不变；对话链路（`dialogue_qa`）的 `SendMessage` 仍保持同步，`A2aAgentRuntime` 不做轮询。

## Goals / Non-Goals

**Goals:**
- 三个超时配置解耦：连接超时、单次 HTTP 请求超时、委托轮询总预算。
- 失败文案按原因分类：超时 / 不可达（若非 200 附状态码）/ 不可用；超时明确说明任务已保留、可重试取回。
- 运行时委托任务异步执行：`SendMessage` 立即返回 `working` 任务，调用方经 `GetTask` 轮询取回终态；同一任务标识并发调用去重。
- Graph 委托日志补齐 taskId、阶段耗时、超时类型，`existingTask` 降级不再静默。

**Non-Goals:**
- 不改变对外 REST 契约、AgentCard 声明或 A2A JSON-RPC 协议版本。
- 不改造对话链路（非 `requirement_analysis`）的同步 `SendMessage` 语义。
- 不引入任务取消接口、不增加数据库/外部依赖、不改变落盘 JSON 字段。
- 不做运行时重启后进行中任务的自动恢复；未完成任务的磁盘文件不落盘，重启后视为不存在（由调用方按幂等键重试重新发起）。

## Decisions

### D1 超时配置拆分与默认值

`GraphA2aProperties` 增加三项，取消旧「单值同时充当连接、请求与轮询超时」：

| 配置项 | 默认值 | 语义 |
| --- | --- | --- |
| `agent.a2a.connect-timeout-ms` | `2000` | TCP 建连超时（`HttpClient.connectTimeout`） |
| `agent.a2a.delegate-timeout-ms` | `30000` | 单次 HTTP 请求上限（`HttpRequest.timeout`），从 15000 上调以覆盖运行时负载峰值与常规响应抖动 |
| `agent.a2a.poll-timeout-ms` | `120000` | 委托轮询总预算，与 Web 控制台 120s 对齐 |

`application.yml` 同步增加环境变量占位符 `A2A_CONNECT_TIMEOUT_MS` / `A2A_DELEGATE_TIMEOUT_MS` / `A2A_POLL_TIMEOUT_MS`。选 record 六个组件（`baseUrl`、`runtimeUrl`、`connectTimeoutMs`、`delegateTimeoutMs`、`pollTimeoutMs`、`delegateEnabled`），紧凑构造器统一兜底默认值；不新增重载构造器，避免 Spring Boot 构造绑定歧义，调用方测试同步更新。

### D2 客户端异常分类与构造器兼容

`A2aTransportException` 增加 `Kind { TIMEOUT, UNREACHABLE, UNAVAILABLE }` 与可选 `statusCode`，保留既有 `(String message)` 构造器（默认 `UNAVAILABLE`，不破坏已有调用与测试）。

`HttpJsonRpcA2aClient` 新增三参构造器 `(baseUrl, connectTimeout, requestTimeout)`，保留二参 `(baseUrl, timeout)` 委托为 `connect=request=timeout` 以兼容 app 侧 `A2aClientConfig` 与既有线缆测试。异常映射：

| 底层异常 / 结果 | Kind | 说明 |
| --- | --- | --- |
| `HttpTimeoutException` | `TIMEOUT` | 单次 HTTP 请求超时 |
| `ConnectException` / `UnknownHostException` | `UNREACHABLE` | 建连失败、未知主机 |
| 非 200 状态码 | `UNREACHABLE` + `statusCode` | 保留状态码供上层文案拼接 |
| `JsonProcessingException`、协议版本不支持、其他异常 | `UNAVAILABLE` | 不可用，不伪装成超时/不可达 |

失败文案仍不暴露异常类名、内部地址。日志 `log.warn` 保留底层异常与 `method`/`url`，便于区分超时类型；不向用户透出地址。

### D3 运行时委托异步化

仅在 `A2aRuntimeEndpoint.sendMessage` 的 `delegation == true`（`analysisMode == requirement_analysis`）分支异步化：

1. 组装 `working` 任务（`A2aTask.of(resolvedTaskId, sessionId, A2aProtocol.TASK_STATE_WORKING, "需求分析进行中", metadata)`），通过 `A2aTaskStore.beginTask(...)` 原子登记。若已存在同 taskId 的非 `failed` 任务（`working` / `completed` / `input-required` / `auth-required`），直接返回既有任务，不重复提交后台任务；`failed` 允许重新发起。
2. 新登记成功则提交后台任务到 `Executors.newVirtualThreadPerTaskExecutor()`（项目 Java 21 且 `spring.threads.virtual.enabled=true`），立即返回 `working` 任务给调用方。
3. 后台任务重建 `TraceContext`（traceId/userId/taskId），执行 `runtime.invoke(...)`，按现有状态映射（`completed` / `input-required` / `auth-required` / `failed`）与 `RequirementAnalysisParser` 生成终态任务，调用 `A2aTaskStore.save` 落盘；任何异常兜底写 `failed` 终态（含「问答服务暂不可用，请稍后重试」文案），避免任务永久停在 `working`。
4. 非委托的对话 `SendMessage` 保持原同步执行路径。

`A2aTaskStore` 增加 `beginTask(String taskId, A2aTask inFlight)`：在 `synchronized` 块内先 `find`（含磁盘加载），存在非 `failed` 返回既有任务，否则把 `working` 任务仅放入内存 `tasks`（不落盘）并返回空。终态仍走 `save` 落盘，落盘格式 `TaskSnapshot` 保持不变。`GetTask` 已有 `find` 可同时读到内存 working 与落盘终态。

### D4 Graph 委托轮询、文案分类与日志

`A2aRequirementAnalysisDelegator`：

- 预检 `existingTask` 命中 `working` 或其他非失败任务时返回给轮询循环，不重复 `SendMessage`；`catch (RuntimeException)` 不再静默，记录 `taskId` 与失败原因。
- 轮询 deadline 使用 `properties.pollTimeoutMs()`，不再使用 `delegateTimeoutMs()`。
- 异常分类映射文案：
  - `Kind.TIMEOUT` 或轮询预算耗尽 → `需求分析超时，任务已保留，可重试取回`
  - `Kind.UNREACHABLE` → `需求分析服务暂不可达，请稍后重试`，有状态码时拼 `（状态码 N）`
  - `Kind.UNAVAILABLE` → `需求分析服务暂不可用，请稍后重试`
  - JSON-RPC `response.error() != null` → `需求分析服务暂不可用，请稍后重试`
- AgentCard `discover()` 失败仍保留既有「需求分析能力暂不可用，请稍后重试」文案（兼容既有测试与语义：发现失败即能力不可用）。
- 日志补齐 `workflowId`、`taskId`、阶段（discover/sendMessage/getTask/轮询）、阶段耗时 `elapsedMs`、轮询次数与异常类型（TIMEOUT/UNREACHABLE/UNAVAILABLE）。

`RequirementApprovalGraph` 已把 `A2aDelegationException.getMessage()` 原样写入 `FAILURE` 并保留 `DELEGATED_TASK_ID`，本次确认并补测透传。

### D5 兼容性与回退

- `agent.a2a.delegate-enabled=false` 时 `A2aRequirementAnalysisDelegator.analyze` 直接返回 `null`，图节点回退本地只读查询，行为不变。
- 新增配置项均有默认值，旧配置文件不新增字段也可启动。
- `HttpJsonRpcA2aClient` 保留二参构造器；app 侧 `A2aClientConfig` 与 `A2aAgentRuntime` 不改签名。

## Risks / Trade-offs

- [运行时重启丢失进行中委托任务] → `working` 状态仅内存不落盘；重启后调用方 `GetTask` 得「任务不存在」并提示可重试，按同一任务标识重新发起即可，不会永久卡在 working。
- [虚拟线程无界并发] → 委托任务由 Graph 侧按确定性 taskId 去重，且仅 `requirement_analysis` 走异步；如需限流，后续可在 `A2aRuntimeEndpoint` 注入有界 `Executor`，当前不引入额外配置。
- [异步后调用方轮询压力增加] → 轮询间隔 200ms、总预算 120s 由 Graph 侧控制；单次 `GetTask` 为内存/文件读取，开销可控。
- [默认单次请求超时从 15s 上调到 30s] → 单次失败等待更久，但异步化后 `SendMessage` 立即返回，实际请求不依赖长耗时分析；`poll-timeout-ms` 单独约束总等待，客户端不会被无限拖住。
- [并发去重锁粒度] → `beginTask` 在 `synchronized(tasks)` 内做查找与登记，临界区只含 map 操作（磁盘加载仅首次），按 taskId 粒度小、冲突低。

## Migration Plan

1. 先落 core 异常分类与超时拆分（向后兼容）。
2. 再落 runtime 异步任务登记与后台执行；既有对话路径不变。
3. 再落 graph 配置、轮询与文案分类，并更新测试与 README。
4. 回滚策略：回退本次提交即恢复同步 SendMessage 与单超时口径；配置项均有默认值，无需数据迁移。

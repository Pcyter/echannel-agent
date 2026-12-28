# Tasks

## 1. 核心客户端：超时拆分与异常分类

- [x] 1.1 `A2aTransportException` 增加 `Kind`（`TIMEOUT` / `UNREACHABLE` / `UNAVAILABLE`）与可选状态码，保留既有构造器；验证：单测断言各构造路径的 `kind`/`statusCode`
- [x] 1.2 `HttpJsonRpcA2aClient` 拆分连接超时与单次请求超时（保留二参构造器兼容），按 D2 映射 `HttpTimeoutException`、连接/未知主机、非 200 状态码与解析异常；验证：新增单测覆盖超时、503 附状态码、连接失败等分类，`A2aAgentRuntimeWireTest` 仍通过
- [x] 1.3 `A2aProtocol` 增加进行中任务状态常量（`TASK_STATE_WORKING` 等）；验证：协议单测断言常量与任务序列化兼容

## 2. 运行时：SendMessage 异步化与并发去重

- [x] 2.1 `A2aTaskStore` 增加 `beginTask` 原子登记进行中任务（复用非 `failed` 既有任务，working 仅内存、终态落盘）；验证：单测覆盖重复登记返回既有任务、`failed` 允许重试、完成结果落盘可被新实例读回
- [x] 2.2 `A2aRuntimeEndpoint` 对 `requirement_analysis` 委托登记 working 任务并立即返回，后台虚拟线程执行并写终态（异常兜底 failed），并发同 taskId 不重复执行；验证：单测覆盖 working→completed/failed 状态机、并发去重与后台 TraceContext
- [x] 2.3 非委托对话 `SendMessage` 保持同步语义；验证：更新既有 `A2aRuntimeEndpointTest`，对话同步与委托异步用例全部通过

## 3. Graph 委托：配置拆分、轮询预算与失败文案分类

- [x] 3.1 `GraphA2aProperties` 增加 `connectTimeoutMs`(2000) / `delegateTimeoutMs`(30000) / `pollTimeoutMs`(120000)，`GraphA2aClientConfig` 用三参构造器装配客户端，`application.yml` 增加配置项；验证：更新 `GraphA2aClientConfigTest` 默认值与覆盖绑定通过
- [x] 3.2 `A2aRequirementAnalysisDelegator` 使用 `pollTimeoutMs` 作为轮询总预算，按异常分类输出超时/不可达（附状态码）/不可用文案，`existingTask` 失败补日志并记录 taskId 与阶段耗时；验证：单测覆盖超时文案、不可达状态码、JSON-RPC 错误、复用 working 任务、轮询超时与 `delegate-enabled=false` 回退
- [x] 3.3 `RequirementApprovalGraph` 确认委托失败文案透传至 `FAILURE` 并保留 `DELEGATED_TASK_ID`；验证：补充图测试断言超时文案与任务标识保留
- [x] 3.4 更新 README「需求审批 Graph 工作流（:8085）」与「A2A / AG-UI 协议分工」两节的超时、轮询与失败文案口径；验证：文档描述与 `application.yml` 默认值一致

## 4. 回归验证

- [x] 4.1 运行相关模块测试（`mvn -o -q -pl echannel-agent-core,echannel-agent-runtime,echannel-agent-graph,echannel-agent-app -am test`）并确认全绿；运行 `openspec validate fix-a2a-delegate-timeout-async --strict` 通过

## Workflow follow-up

- Review the completed work, then archive this change after the project's review requirements are satisfied.

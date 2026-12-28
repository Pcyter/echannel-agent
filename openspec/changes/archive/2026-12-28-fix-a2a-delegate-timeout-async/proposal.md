# Proposal: 修正 A2A 委托分析的超时口径并把 SendMessage 改为异步任务

## Why

2026-12-28 的日志显示，界面上「需求分析服务暂不可达」并非对端不可达，而是本项目客户端在 15s 时放弃等待抛出的 `HttpTimeoutException`：graph 日志 8 次失败全部是该异常，而同批次 7 个失败委托中 6 个在运行时侧最终 `state=completed`（落盘时间比客户端报错晚 4–29 秒）；8082 审计显示单次模型调用耗时均值 12.8s、峰值 33.2s，已超过整条委托的 15s 预算。

由此暴露两个结构性问题：一是**超时被当作不可达上报**，把「慢」说成「死」，用户只能盲重试；二是 `HttpJsonRpcA2aClient` 注释承诺的「SendMessage 返回任务后由 GetTask 轮询、不依赖单次 HTTP 超时」在实现上并不成立——运行时侧 `SendMessage` 同步执行完整轮 ReAct 后直接返回终态，调用方的轮询兜底实际是死代码。同一用户点击重试即可通过（命中已完成任务复用），所以表现为「偶现」。

## What Changes

- **超时口径拆分**：新增 `agent.a2a.connect-timeout-ms`（默认 2000）与单次请求超时分离；`agent.a2a.delegate-timeout-ms`（默认 15000）语义收窄为「单次 HTTP 请求上限」并上调默认值；轮询总预算独立为 `agent.a2a.poll-timeout-ms`（默认 120000，与 Web 控制台 120s 对齐），三者不再共用一个数值。
- **失败文案按原因分类**：超时报「需求分析超时，任务已保留，可重试取回」；连接失败、未知主机、非 200 状态码仍报「不可达」并附状态码；JSON-RPC 错误报「不可用」。**不再把超时说成不可达**，也不把传输失败写成业务降级结论。
- **SendMessage 异步化**：运行时收到委托任务后登记任务并立即返回进行中状态，分析在后台执行；调用方按同一任务标识轮询到终态。调用方既有的轮询分支由此真正生效，单次 HTTP 往返不再被整轮分析时长绑架。
- **同任务并发去重**：同一委托任务标识已有在跑的分析时，不重复发起第二轮分析，返回进行中状态；`existingTask` 当前静默 `catch (RuntimeException) { return null; }` 的降级路径补日志（含失败原因与 taskId），不再吞掉「复用未命中」的证据。
- **可观察性**：委托链路日志补齐 taskId、阶段耗时、超时类型（连接/请求/轮询），使「慢」与「死」在日志里可区分。
- **非 BREAKING**：对外 REST 契约（submit/decide 仍同步推进到人工中断点）、五进程与 `-Embedded` 拓扑、`agent.a2a.delegate-enabled=false` 回退路径均不变；新增配置项均带默认值，不配也可用。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

- `a2a-agent-interop`: 收紧「基于消息与任务的跨服务调用」——SendMessage SHALL 尽快返回可查询的任务标识与进行中状态，长耗时分析由调用方按任务查询完成，不得让单次 HTTP 请求超时决定任务成败；收紧「调用失败可读且不污染本地状态」——超时与不可达须分别呈现，超时提示须说明任务已保留、可重试取回。
- `graph-requirement-workflow`: 收紧「委托失败时保持可恢复状态并诚实降级」——补充超时分支的可读提示口径（区分超时/不可达/不可用），并明确同一流程实例重复委托须命中已存在的远端任务而非重新发起分析。

## Impact

- **核心客户端**：`echannel-agent-core` 的 `HttpJsonRpcA2aClient`（异常分类、连接与请求超时分离）、`A2aProtocol`（进行中任务状态常量）。
- **工作流服务**：`echannel-agent-graph` 的 `A2aRequirementAnalysisDelegator`（轮询与复用日志、文案分类）、`GraphA2aProperties`/`GraphA2aClientConfig`（新增与收窄配置项）、`application.yml`、`RequirementApprovalGraph`（失败态文案透传）。
- **运行时服务**：`echannel-agent-runtime` 的 `A2aRuntimeEndpoint`（SendMessage 改为登记任务即返回、后台执行）、`A2aTaskStore`（进行中状态与并发去重登记）。
- **文档**：`README.md`「需求审批 Graph 工作流（:8085）」与「A2A / AG-UI 协议分工」两节的超时与轮询口径需与实现对齐，消除注释/文档与实现不一致。
- **测试**：补超时分类、异步任务状态机、并发去重、`delegate-enabled=false` 回退四类用例；既有五进程 e2e 与审批流冒烟需回归。
- **接口 / 数据 / 依赖**：对外 REST 契约不变，无数据库结构变更，无新增依赖；运行时任务落盘格式不变（`data/a2a-tasks`）。

# Proposal: 给对话流式链路的跳转点补「可核对」注释

## Why

`POST /api/v1/chat/stream` 到真正改数据之间要跨 11 个跳转点，横跨 `app`、`runtime`、`core` 三个模块，`embedded` 模式下还全部挤在同一个 JVM 里。现在这条链路上没有任何一处注释说明「控制权从哪来、交给谁、正常跑起来该看到什么、在哪一层断了算哪一类问题」，于是三个具体症状反复出现：

- **读不出顺序**。`ChatStreamController` 的 Javadoc 只讲了 SSE 帧语义（`thinking`/`result`/`error`），从「谁调用运行时」到「工具在哪个进程执行」整段是空白；`AgentScopeDialogueRuntime` 的 1,100+ 行里，`buildAgent`、`streamEvents`、`resolveAndReview` 三处关键分支没有一句说话。
- **分不清责任层**。排障时常见误判：把「没勾写授权」的中文提示当成模型故障，或把「模型没调工具」当成「一定没写入」——后者实际不成立，`resolveAndReview` 的审批编排也会直接调写工具。
- **定位「工具跑在哪台进程」要翻四个文件**。答案取决于 `agent.runtime.mode`（默认 `embedded`）与 `A2aAgentRuntime` 的注解条件，而这个分岔口在代码里没有痕迹。

本次不新增能力、不修 Bug，只把这条链路的**事实**写成注释，让下一个人（或评审时的自己）不用重新推导一遍。

## What Changes

- **在 11 个跳转点补注释**，每处统一写四要素：`控制权从哪来` → `交给谁` → `正常信号` → `失败分界`。跳转点与编号固定为：[1] `ChatStreamController.stream`、[2] `ChatTurnOrchestrator.prepare`、[3] `streamReply`、[4] `AgentRuntime` 注入点、[5] `AgentScopeDialogueRuntime.invokeStream`、[6] `buildAgent`、[7] `streamEvents` 主循环、[8] 模型返回 tool_call、[9] `AuthorizingAgentTool.callAsync`、[10] `RequirementQueryTool.invoke`、[11] `RdmpClient` 数据面出口。
- **只写代码能证明的事**。注释内容以当前源码为准；无法从代码确认的行为（例如生产环境是否开启 `VITE_AGUI_ENABLED`）不得写进注释，或在注释中显式标注「未验证」。
- **交叉引用不复制**。编号注释之间用「见 [7]」互相指向，避免同一段链路被复制成两份而先漂移。
- **零行为变更**：不改方法签名、不改日志、不改配置、不改测试、不调整字段与方法顺序；仅新增行内注释与 Javadoc 段落。
- **明确不做什么**：不新增注释覆盖率校验、不为注释写测试、不改 `ops-observability` 与 `dev-standards` 正文（本项目既有先例把注释归为实现层源码契约，见已归档的 `add-controller-javadoc-and-logs`）。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

无。本次为纯注释变更，不改变任何系统行为，`.openspec.yaml` 置 `skip_specs: true`。

## Impact

- **代码**：`echannel-agent-app`（`controller/ChatStreamController`、`controller/ChatTurnOrchestrator`）、`echannel-agent-runtime`（`dialogue/AgentScopeDialogueRuntime`、`dialogue/AuthorizingAgentTool`、`rdmp/RequirementQueryTool`）、`echannel-agent-core`（`runtime/AgentRuntime` 若需补端口说明）、`echannel-agent-runtime`（`rdmp/RdmpClient` 出口注释），合计约 6 个文件、11 处。
- **接口契约**：无。端点、入参、响应、错误码、SSE 帧结构全部不变。
- **规模**：预计新增 80–120 行注释；注释不计入有效代码行，`slim-code-30` 的精简结论不受影响。
- **漂移风险**：注释是唯一可能过期的产物。收口方式是 tasks 里一道「注释与当前代码逐条对照」的核对，而不是引入自动化校验。
- **依赖**：无新增。

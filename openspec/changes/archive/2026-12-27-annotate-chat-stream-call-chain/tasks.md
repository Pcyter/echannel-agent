# Tasks

## 1. app 侧：入口与编排（信息点 [1]–[4]）

- [x] 1.1 在 `ChatStreamController.stream` 的方法 Javadoc 补「链路位置 [1]」段：控制权来自客户端 SSE、去向是 [3]、正常信号（`chat.stream` 日志 + 15s 心跳注释 + `result` 帧）、失败分界（`error` 帧仅覆盖传输与未预期异常）；验证：读该文件 diff 确认只新增注释、方法签名与注解未变，`mvn -q -pl echannel-agent-app -am -DskipTests compile` 通过
- [x] 1.2 在 `ChatTurnOrchestrator.prepare` 上方加 [2] 行内注释（追加用户消息、确定 `maxRounds`、幂等键为 `userId|sessionId|taskId` 且仅在带 `X-Task-Id` 时成立），在 `streamReply` 上方加 [3] 行内注释（纯转发，`progress` 即 SSE 帧出口）；验证：两处注释均含「来源→去向→正常信号→失败分界」四要素，编译通过
- [x] 1.3 在 `ChatTurnOrchestrator` 的 `agentRuntime` 字段处标注 [4] 分岔：取值由 `agent.runtime.mode` 决定（默认 `embedded` 在本进程执行，`a2a` 经 `A2aAgentRuntime` 转发 `:8082`）；验证：注释中出现配置键与两个取值，编译通过

## 2. runtime 侧：运行时与 ReAct 循环（信息点 [5]–[8]）

- [x] 2.1 给 `AgentScopeDialogueRuntime.invokeStream` 补 [5] 段：会话按 `(userId, sessionId)` 复合键隔离、续跑请求的重放判定、`maxIters` 被夹在 `[1, HARD_MAX_ROUNDS]`；验证：`mvn -q -pl echannel-agent-runtime -am -DskipTests compile` 通过，注释未描述与代码不符的行为
- [x] 2.2 在 `buildAgent` 上方补 [6]：只注册 4 个 `DIALOGUE_TOOLS`、每个包一层 `AuthorizingAgentTool`、每轮重建（授权清单按轮独立）；验证：编译通过，且注释列出的工具名与 `DIALOGUE_TOOLS` 常量一致
- [x] 2.3 在 `agent.streamEvents(...)` 调用处补 [7]：ReAct 循环本体、整体超时、两类降级（输出截断 / 出网内容被拦截）；验证：编译通过，并逐条对照 `catch` 分支确认注释与实现一致
- [x] 2.4 在模型返回 `tool_call` 的边界处补 [8]：工具名必须命中注册表、参数 schema 不声明 `required`（必填由工具自身校验并给中文提示）；验证：编译通过，注释中的 schema 结论与 `AuthorizingAgentTool.getParameters` 实现一致

## 3. runtime 侧：授权闸门与数据面出口（信息点 [9]–[11]）

- [x] 3.1 在 `AuthorizingAgentTool.callAsync` 与 `checkPermission` 处补 [9]：只读放行、写工具须在本轮 `allowedTools` 内、拒绝时返回中文说明而不抛异常、同「工具+入参」复用首次结果；验证：`mvn -q -pl echannel-agent-runtime -am test -Dtest=AuthorizingAgentToolTest` 通过（用例原样通过即说明未改行为）
- [x] 3.2 在 `RequirementQueryTool.invoke` 处补 [10]：工具实现落在数据面客户端；同时点明「写操作不只发生在模型 tool_call，`resolveAndReview` 的编排路径也会调用写工具」，防止把「模型没调工具」误判为「没有写入」；验证：注释结论可在 `AgentScopeDialogueRuntime` 中找到对应调用点，编译通过
- [x] 3.3 在 `RdmpClient` 的三个写调用（创建 / 流转 / 驳回）处补 [11]：这是整条链路唯一真正改数据的位置、请求需带同源 `traceId`；验证：注释指向的路径与 `RdmpClient` 实际 URI 一致，编译通过

## 4. 一致性与交付收口

- [x] 4.1 产出 11 处注释的对照清单（编号、方法、含四要素与否、是否误用行号锚点），确认全部锚定方法/类/常量而非行号；验证：清单逐条勾选，任一处缺要素即回补
- [x] 4.2 用 `git diff --stat` 与逐文件 diff 核对：改动只含新增注释行，无删除行、无方法签名/日志/配置/测试变化；验证：任一文件出现非注释改动即回退该文件并重做
- [x] 4.3 受影响模块全量构建通过，确认无编译回归；验证：`mvn -q -pl echannel-agent-app,echannel-agent-runtime -am -DskipTests package` 退出码为 0

## Workflow follow-up

详见 `annotation-map.md`（对照清单 + 验证记录）。构建统一以 `-o -llr` 在离线本地仓库执行：内网制品库当前不可达，需绕过远程 BOM 解析。

- 按项目评审要求完成评审后归档本次变更。
- 本次 `skip_specs: true`，归档时无需同步主规格；归档后确认 `openspec/specs` 无残留引用。

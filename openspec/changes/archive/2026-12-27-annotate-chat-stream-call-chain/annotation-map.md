# 注释对照清单（信息点 [1]–[11]）

对应 `tasks.md` 任务 4.1。编号锚定**方法名 / 字段名 / 类名**，注释正文里不出现任何 `L84` 形式的行号；下表右列的行号仅供本次核对定位，不作为注释内容。

| 编号 | 文件 | 锚定对象 | 形态 | 来源 | 去向 | 正常信号 | 失败分界 | 行号引用 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| [1] | `echannel-agent-app/.../ChatStreamController.java` | `stream` 方法 Javadoc | Javadoc | 网关进来的 POST | `ChatTurnOrchestrator#prepare` / `#streamReply` | `chat.stream` 日志 + 15s 心跳注释 + `result` 帧 | 仅传输/未预期异常发 `error` 帧，业务降级走 `result` | 无 |
| [2] | `echannel-agent-app/.../ChatTurnOrchestrator.java` | `prepare` 方法 Javadoc | Javadoc | `ChatStreamController` | `#streamReply` 或 `#invokeSync` | `idempotencyKey` 非空（需带 `X-Task-Id`，键为 `userId｜sessionId｜taskId`） | 本方法只读会话、不执行工具，工具与模型问题全在下游 | 无 |
| [3] | 同上 | `streamReply` 方法 Javadoc | Javadoc | `#prepare` | `AgentRuntime#invokeStream` | 运行时阶段回调逐帧回传（`progress` 即 thinking 帧出口） | 本方法不捕获异常，下游降级或异常由调用方决定发 `result` / `error` | 无 |
| [4] | 同上 | `agentRuntime` 字段 Javadoc | Javadoc（分岔说明） | `#streamReply` | 由 `agent.runtime.mode` 取值决定：`embedded` → 本进程；`a2a` → 转发 `:8082` | 两种模式都回 `AgentReply`，上层不区分 | `a2a` 模式下工具日志只在 `:8082`，本进程看不到工具调用，不能据此判断「工具没执行」 | 无 |
| [5] | `echannel-agent-runtime/.../AgentScopeDialogueRuntime.java` | `invokeStream` 方法 Javadoc | Javadoc | `ChatTurnOrchestrator#streamReply` | `buildAgent` 装配 agent，随后进入 [7] 的循环 | 会话按 `(userId, sessionId)` 复合键命中、续跑重放原输入、`maxIters` 夹在 `[1, HARD_MAX_ROUNDS]` | 输出截断 / 出网拦截 / 通道异常均在本方法内降级为可读回复，不向上抛 | 无 |
| [6] | 同上 | `buildAgent` 方法 Javadoc | Javadoc | [5] 的调用 | `Toolkit` 只注册 `DIALOGUE_TOOLS` 的 4 个工具（创建/查询/审批/驳回），各包一层 `AuthorizingAgentTool` | 每轮重建，写授权清单按轮独立 | 注册表里没有的工具，模型产出同名 `tool_call` 也路由不到 | 无 |
| [7] | 同上 | `streamEvents(...)` 上方行内注释 | 行内 | [6] 装配好的 agent | 循环内反复「想 → 调工具 → 看结果」 | `thinking.result()` 取到最终 `reply`，随后进实体解析与审批编排 | `maxIters` 到顶收敛 + 整体超时；截断/出网拦截在 `catch` 降级，其它通道异常走兜底 `catch` | 无 |
| [8] | 同上 | 同一处行内注释（紧随 [7]） | 行内 | 模型产出的 `tool_call` | [9] 授权闸门（`Toolkit` 按名字路由） | 工具结果回灌模型、进入下一轮 | 工具名不在 [6] 注册集合即路由不到；参数不合法由工具自身校验并给中文提示（schema 不声明 `required`） | 无 |
| [9] | `echannel-agent-runtime/.../AuthorizingAgentTool.java` | `callAsync` 上方行内注释 | 行内 | [8] 的 `Toolkit` 路由 | `delegate.invoke` → [10] 工具实现 / [11] 改数据 | `recorder.recordOk` 记下「工具+入参+结果摘要」 | 只读放行、写工具须在本轮 `allowedTools`；被拒回中文说明不抛异常；同「工具+入参」复用首次结果 | 无 |
| [9] 辅助 | 同上 | `checkPermission` 方法体内一行 | 行内（判定点） | — | — | — | 默认拒绝：写工具不在授权清单即「需要授权」（与主块同一事实，按 D3 不重复展开） | 无 |
| [10] | `echannel-agent-runtime/.../RequirementQueryTool.java` | `invoke` 上方行内注释 | 行内 | [9] 放行后的 `delegate.invoke` | `RdmpClient` 只读分页与写接口（见 [11]） | 回一个 `ToolResultBlock`（text 或 data） | 数据面异常抛上去由 [9] 包成中文 `error` 块，不中断整轮 | 无 |
| [10] 提醒 | 同上 | 同一处行内注释 | 行内 | — | — | — | 写操作还由 `AgentScopeDialogueRuntime` 的审批编排直接触发，不能用「模型没调工具」推断「没有写入」 | 无 |
| [11] | `echannel-agent-runtime/.../RdmpClient.java` | `create` 上方行内注释 | 行内 | [10] 工具实现与运行时审批编排 | 需求平台 HTTP `/api/v1/requirements` | 解包出 `RequirementView` | 4xx/5xx → `ToolException`（带 code/msg/traceId）；连不上 → `RdmpUnavailableException`（文案带「需求平台」，不与「不存在」混淆） | 无 |
| [11] 辅助 | 同上 | `transition` 上方行内注释 | 行内（同一出口） | — | 同一个 `/api/v1/requirements/{id}/transitions` | 同上 | 同上；`approve` / `reject` 按 `body.action` 分流工具别名 | 无 |

## 与提案文档的口径差异

`proposal.md` / `design.md` 写的是「11 处注释」，实际落成 **13 个注释块**：`[9]` 与 `[11]` 各拆成「主块 + 辅助行」。差异原因：

- `[9]` 主块讲闸门语义，`checkPermission` 内的辅助行标出「默认拒绝」的具体判定位置，便于排查时一眼定位；
- `[11]` 两个写方法各自独立（创建 vs 流转），把一个编号挂在两个跳转语句上比复制编号更不易漂移。

编号体系仍为 [1]–[11]，辅助行不占新编号（D3：同一事实只展开一处）。

## 验证记录

- 编译：`mvn -o -llr -q -pl echannel-agent-app,echannel-agent-runtime -am -DskipTests compile` 退出码 0。
- 授权用例：`mvn -o -llr -pl echannel-agent-runtime -am test "-Dtest=AuthorizingAgentToolTest" "-Dsurefire.failIfNoSpecifiedTests=false"` → `Tests run: 6, Failures: 0, Errors: 0`。
- 打包：`mvn -o -llr -pl echannel-agent-app,echannel-agent-runtime -am -DskipTests package` → BUILD SUCCESS，产出 `echannel-agent.jar`、`echannel-agent-runtime.jar`。
- 偏离说明：内网制品库 `artifact.nc.rdcloud.4c.hq.cmcc:80` 当前不可达，直接联网构建会在 BOM 解析处失败；实际改用**离线 + 传统本地仓库**（`-o -llr`，仓库 `E:\dev\apache-maven-3.8.2\Repositories`，其中已有 `spring-boot-dependencies:4.2.1`）。命令语义不变，仅绕过远程解析。
- diff 核对：`git diff --numstat` 六个文件全为「新增 N / 删除 0」，合计新增 63 行；逐行检查新增行均以 `//`、`*`、`/**` 开头，无代码行、无签名/日志/配置/测试改动。

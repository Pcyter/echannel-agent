# Tasks

## 1. 规约条款与例外清单

- [x] 1.1 在 `.claude/skills/dev-standards/SKILL.md` 的 A1 段追加 `A1-4`【强制】：源码引用类型 MUST 只用简单类名，全限定名只允许出现在 `import`/`package`、`{@link}` 与字符串/配置文本中；已 import 又写全限定同样判违反；嵌套类型按 `import 外层类.内层类` 导入。验收：打开文件可见 `A1-4` 完整条款，且措辞为"是/否"可判定（不含"尽量/注意/合理"）。
- [x] 1.2 同文件头部署名升 `v1.0.8`（`metadata.version`、标题行、`**版本**` 三处一致），变更日志新增一条：新增 A1-4、存量 117 处清零、例外 1 处，触发原因写"懒于补 import 导致调用点带包路径、按简单名检索会漏"。验收：三处版本号一致且变更日志首条日期为本次变更日期。
- [x] 1.3 在条款末尾登记例外清单：`AuthorizingAgentTool`（`implements` agentscope `AgentTool`，与本项目 `com.nxch.agent.core.tool.AgentTool` 同名），并写明"例外不得扩散、不得用反射绕行"。验收：例外清单含文件路径与冲突对象两个类型全名。

## 2. core 与 model 模块

- [x] 2.1 `echannel-agent-core` 的 `A2aProtocol`（2 处：`new java.util.LinkedHashMap<>()`、`new java.util.ArrayList<>()`）补 `import java.util.ArrayList;`、`import java.util.LinkedHashMap;` 后改简单名。验收：`mvn -q -DskipTests compile -pl echannel-agent-core -am` 通过。
- [x] 2.2 `echannel-agent-model` 的 `DefaultAgentRuntime`（2 处：`com.nxch.agent.core.guard.DenialReason`，同文件未 import）补 import 后改 `DenialReason`。验收：`mvn -q -DskipTests compile -pl echannel-agent-model -am` 通过。

## 3. runtime 模块

- [x] 3.1 `RedisConversationHistoryStore`（9 处）：`maskTurn` 内 5 处属"已 import 仍写全限定"（`AssistantSnapshot`、`Evidence`）→ 直接删包路径；`Action`、`Clarification`（各 2 处，未 import）→ 补 `import com.nxch.agent.core.runtime.Action;`、`...Clarification;`。验收：该文件内 `maskTurn` 方法体 20 行内无 `com.nxch.` 命中，模块编译通过。
- [x] 3.2 `RdmpClient`（6 处）：`ResourceAccessException` 补 `import org.springframework.web.client.ResourceAccessException;`；`java.util.Optional.ofNullable` 4 处改 `Optional.ofNullable`（文件已 import `Optional`）。验收：文件内无 `org.springframework.` / `java.util.` 类型位置命中。
- [x] 3.3 `A2aRuntimeEndpoint`（3 处：2 处 `new java.util.LinkedHashMap<>`、1 处 `UserFacingText.reason`）与 `RequirementCreateTool`（2 处 `new com.nxch.agent.core.tool.ToolException`）补 import 后改简单名。验收：模块编译通过，`com.nxch.agent.runtime.dialogue.UserFacingText` 与 `ToolException` 均在 import 区可见。
- [x] 3.4 `AuthorizingAgentTool`（1 处例外）：`implements io.agentscope.core.tool.AgentTool` 保留全限定名并加行尾注释 `// 与本项目 com.nxch.agent.core.tool.AgentTool 同名，Java 无 import 别名`；同文件其余位置不动。验收：该文件 import 区外的全限定名命中数恰为 1，且与条款 1.3 的登记一致。

## 4. graph 与 app 模块

- [x] 4.1 `RequirementApprovalGraph`（4 处）：`com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis` 3 处改为 `import com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis;` + 简单名；`java.util.function.Function` 1 处补 import。验收：文件中不再出现 `A2aProtocol.RequirementAnalysis` 全路径，嵌套类型 import 行存在。
- [x] 4.2 `A2aGraphEndpoint`（1 处 `java.util.Arrays.stream`）、`WorkflowCheckpointProperties`（1 处 `java.util.Locale.ROOT`）、`RequirementWorkflowController`（1 处 `java.util.List.of()`）补 import 后改简单名。验收：`mvn -q -DskipTests compile -pl echannel-agent-graph -am` 通过。
- [x] 4.3 `ChatTurnOrchestrator`（3 处）：2 处 `java.util.concurrent.locks.ReentrantLock`（已 import `ReentrantLock`）删包路径；1 处 `new java.util.LinkedHashMap<>()` 补 import。验收：`mvn -q -DskipTests compile -pl echannel-agent-app -am` 通过。

## 5. gateway 与 rdmp 模块

- [x] 5.1 `RateLimitFilter`（2 处 `java.util.List`，文件已 import `List`）删包路径；`TraceHeaderFilter`（1 处 `java.util.List`）补 import 后改简单名。验收：`mvn -q -DskipTests compile -pl echannel-agent-gateway -am` 通过。
- [x] 5.2 `RequirementDtos`（2 处）：`java.util.List` 补 import；`com.nxch.agent.rdmp.entity.ReqRequirement` 补 import 后改简单名，并确认与同文件其他 `Req*` 类型无同名冲突。验收：`mvn -q -DskipTests compile -pl echannel-agent-rdmp -am` 通过。

## 6. 测试代码（25 文件 77 处）

- [x] 6.1 高密度四个文件：`A2aRuntimeEndpointTest`（14）、`RequirementApprovalGraphTest`（8，含 3 处嵌套 `A2aProtocol.RequirementAnalysis`）、`ErrorMappingTest`（10，含 3 处注解全限定名）、`RequirementWorkflowControllerTest`（7）补 import 后改简单名。验收：四个文件 import 以外的全限定名命中为 0，`mvn -q -DskipTests test-compile -pl echannel-agent-runtime,echannel-agent-graph,echannel-agent-rdmp -am` 通过。
- [x] 6.2 其余 21 个测试文件（各 1–4 处，含 `AgentScopeModelAdapterTest`、`ChatControllerTest`、`AgentScopeDialogueRuntimeTest`、`A2aAgentRuntimeTest`、`AdminControllerTest`、`A2aRequirementAnalysisDelegatorTest`、`DialogueReplayContractTest`、`DialogueMemoryIntegrationTest`、`ChatTurnOrchestratorTest`、`RequirementApiContractTest` 等）逐个补 import 后改简单名。验收：全仓测试源码 import 以外的命中为 0（字符串内类名除外）。
- [x] 6.3 确认 `RequirementAnalysisParserTest:52` 断言消息里的 `java.lang.IllegalStateException` 未被修改，作为"字符串内类名不属本条"的反例保留。验收：该行文本与变更前逐字一致。

## 7. 集成验收

- [x] 7.1 全仓复核归零：按 design.md 的 grep 口径（行首非 `import`/`package`、排除引号内命中）跑一遍，命中只剩 2 处——`AuthorizingAgentTool` 的例外与 `RequirementAnalysisParserTest` 的字符串。验收：输出条目数 == 2 且位置与预期一致。
- [x] 7.2 全量构建与测试：`mvn -q clean test` 通过，无新增失败用例；`git diff --stat` 确认只涉及 `.java` 与两个文档文件，无 `pom.xml` 变更。验收：构建退出码 0，diff 文件清单符合预期。

## Workflow follow-up

- 归档本变更，归档时把 `specs/dev-standards/spec.md` 的两条 ADDED 要求同步进主规格 `openspec/specs/dev-standards/spec.md`。
- 归档后核对主规格中不再残留"允许正文写全限定名"类旧口径。

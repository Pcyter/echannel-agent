# Proposal

## Why

全仓 Java 源码里有 117 处在 `import` 之外直接把包路径写进类型位置（`java.util.List`、`com.nxch.agent.core.runtime.Evidence`、`java.util.concurrent.locks.ReentrantLock` 等），分布在 40 个文件（主代码 15 个文件 40 处、测试 25 个文件 77 处）。其中 10 处所在文件**已经 import 了同一个类型**却仍在正文里写全限定名（`RedisConversationHistoryStore:282/283/285/296/297` 的 `AssistantSnapshot`、`Evidence`，`ChatTurnOrchestrator:56/151` 的 `ReentrantLock`，`RateLimitFilter:57` 的 `List`），说明这不是"有冲突才这么写"的约定做法，而是懒于补 import 的个人习惯。

后果是可判定的：调用点噪声大、按简单名检索/重构会漏、包路径一改要同时改多处、评审看不出一个类到底依赖了哪些类型；而真正非写全限定名不可的同名冲突全仓只有 1 处（`AuthorizingAgentTool:29` 同时依赖本项目 `core.tool.AgentTool` 与 agentscope `io.agentscope.core.tool.AgentTool`）。

规约 A1 段（命名与常量）目前只约束类名、方法名、常量名与包名写法，没有一条管"类型引用怎么写"，评审遇到全限定名只能凭感觉提建议，无法判定是否算缺陷。本次一次清干净并把判据写进规约。

## What Changes

- **规约条款**：`dev-standards` 升 v1.0.8，A1 段新增 `A1-4`【强制】——源码中引用类型 MUST 只用简单类名，全限定名只允许出现在 `import`/`package` 语句、`{@link}` 与字符串/配置文本中；已 import 又写全限定同样判违反；嵌套类型按 `import 外层类.内层类` 导入；唯一例外是同名冲突时对"非主体一方"保留全限定名并加行尾注释与例外清单登记。
- **存量清零（117 处）**：
  - 补 import（105 处）：`java.util.*`、`java.time.*`、`org.springframework.*`、`org.hamcrest.Matchers`、`org.assertj.core.api.Assertions` 等按需补 `import`，正文改简单名。
  - 删冗余限定（10 处）：所在文件已 import 同一类型，直接去掉包路径。
  - 嵌套类型导入（6 处）：`com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis` 改为 `import com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis;`（`RequirementApprovalGraph` 3 处、`RequirementApprovalGraphTest` 3 处）。
  - 唯一例外（1 处）：`AuthorizingAgentTool:29` 的 `implements io.agentscope.core.tool.AgentTool` 保留全限定名并加行尾注释，写入规约例外清单；同文件其余位置仍用简单名。
  - 字符串内类名不动：`RequirementAnalysisParserTest:52` 断言消息里的 `java.lang.IllegalStateException` 属文本内容，不受本条约束。
- **不做**：不改任何包名、不改对外契约与行为、不动 `pom.xml`、不动 `echannel-agent-web` 的 TS/Vue import 约定（另行治理）。
- **BREAKING**：无。全限定名与 import 后的简单名指向同一类型，纯写法等价替换。

## Capabilities

### New Capabilities

- 无。

### Modified Capabilities

- `dev-standards`: 新增"类型引用一律经 import 引入"的判据（A1-4）与同名冲突例外清单，使评审能判定正文里的全限定类名是否算阻断项。

## Impact

- 主代码 15 个文件 40 处：`echannel-agent-runtime`（`RedisConversationHistoryStore` 9、`RdmpClient` 6、`A2aRuntimeEndpoint` 3、`RequirementCreateTool` 2、`AuthorizingAgentTool` 1）、`echannel-agent-graph`（`RequirementApprovalGraph` 4、`A2aGraphEndpoint` 1、`WorkflowCheckpointProperties` 1、`RequirementWorkflowController` 1）、`echannel-agent-app`（`ChatTurnOrchestrator` 3）、`echannel-agent-core`（`A2aProtocol` 2）、`echannel-agent-gateway`（`RateLimitFilter` 2、`TraceHeaderFilter` 1）、`echannel-agent-model`（`DefaultAgentRuntime` 2）、`echannel-agent-rdmp`（`RequirementDtos` 2）。
- 测试 25 个文件 77 处：集中在 `A2aRuntimeEndpointTest`（14）、`RequirementApprovalGraphTest`（8）、`ErrorMappingTest`（10，含 3 处注解上的全限定名）、`RequirementWorkflowControllerTest`（7），其余 21 个文件各 1–4 处。
- 文档：`.claude/skills/dev-standards/SKILL.md`（v1.0.7 → v1.0.8）、`openspec/specs/dev-standards/spec.md`（一条要求）。
- 编译面：仅新增 `import` 行与重写类型引用，模块依赖与 bean 装配不变；验证口径为全模块 `compile` + 全量测试 + 复核 grep 归零。

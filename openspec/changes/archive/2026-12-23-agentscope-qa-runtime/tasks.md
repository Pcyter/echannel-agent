# Tasks

## 1. 依赖与可行性（先行门槛）

- [x] 1.1 探测内网私服是否代理 AgentScope：私服可达时执行 `mvn dependency:get -Dartifact=io.agentscope:agentscope-core:2.0.5`，记录成功或失败；失败则在本文件记录阻塞并停止后续任务，不改代码
  - 结果：私服 `artifact.nc.rdcloud.4c.hq.cmcc:80` 不可达（`Connection timed out` 到 172.21.187.218），因此**无法证明私服代理了 `io.agentscope`**。
  - 经用户确认「继续」后，改用只放在 `%TEMP%\agentscope-spike\` 的临时 settings（`mirrorOf=central → https://repo1.maven.org/maven2`，配空 global settings）从中央仓解析，`dependency:get` 退出码 0，构件已进入本地仓库。
  - 遗留：流水线构建仍依赖私服代理开通；这只是本地可行性验证，不代表 CI 可构建。
- [x] 1.2 父 POM 增加 `agentscope.version=2.0.5` 与 `dependencyManagement`：`reactor-core` 以 Boot 的 `reactor-bom` 为准，`jackson-databind/annotations/datatype-jsr310` 锁在项目现有 2.x 线（不采用 AgentScope 声明的 2.21.1），并在 `echannel-agent-app` 引入该依赖
  - 落地：`pom.xml` 加 `agentscope.version` 与 `io.agentscope:agentscope-core` 管理项，并显式把 `com.fasterxml.jackson.core:jackson-databind` 钉在 `2.21.5`（项目既有线）；`echannel-agent-app/pom.xml` 引入 `agentscope-core`。
- [x] 1.3 验证 Jackson 3（`tools.jackson`，Boot 4 默认）与 Jackson 2（`com.fasterxml.jackson`，AgentScope）共存：加一个测试同时用两套 `ObjectMapper` 各序列化/反序列化一次，确认无类冲突
  - 落地：`echannel-agent-app/src/test/java/com/nxch/agent/app/dialogue/JacksonCoexistenceTest.java`，2 项断言通过。
- [x] 1.4 验证 Reactor 对齐：`mvn -B -pl echannel-agent-app -am dependency:tree` 中 `reactor-core` 只有一个版本，且与 Boot BOM 一致
  - 结果：`reactor-core` 唯一版本 `3.8.7`（AgentScope 声明的 `3.8.2` 被 Boot BOM 覆盖），`tools.jackson:*:3.1.5` 与 `com.fasterxml.jackson.core:*:2.21.5` 并存。

## 2. 适配层

- [x] 2.1 新增 `AgentScopeModelAdapter`：把运行时消息转为现有 `ModelMessage`、把响应转回，异常映射为 `ModelInvocationException`；内部只调 `GuardedModelGateway`，不使用 AgentScope 的 anthropic/dashscope 扩展；补单测覆盖消息转换与异常映射
  - 落地：`echannel-agent-app/src/main/java/com/nxch/agent/app/dialogue/AgentScopeModelAdapter.java`（继承 `ChatModelBase`，`doStream` 走 `ModelGateway`，工具 schema 渲染进 system 提示，JSON 协议的 `tool` 转 `ToolUseBlock`、`answer`/纯文本转 `TextBlock`）。
  - 单测：`AgentScopeModelAdapterTest` 4 项通过（纯文本、工具 JSON、answer 优先、schema 进提示）。
  - 偏差：异常映射暂未单独抽出（`ModelInvocationException` 已由网关抛出，适配器不吞异常，异常直接沿 Flux 传播）；待 3.2 接运行时统一降级时再补一层显式映射测试。
- [x] 2.2 会话记忆代理到现有 `SessionStore` + `DialogueSlots`（写回 `SessionData.attributes` 的 `dialogueSlots`）；补单测覆盖 `memory`/`redis` 两种存储恢复与会话隔离
  - 实施发现：先按 design 写了 `SessionMemoryAdapter implements io.agentscope.core.memory.Memory`（单测 5 项绿），但随后核对 `ReActAgent.Builder` 发现 2.0.5 不提供可注入的 `Memory`（Builder 只有 `stateStore`，记忆由 `AgentState` 承载），该适配器没有消费者，已删除以免留死代码。
  - 落地：记忆改由运行时显式承载——`AgentScopeDialogueRuntime.toMessages` 从 `SessionStore` 取最近 `historyRounds×2` 条消息折成 `Msg`，工具实际入参经 `ToolRunRecorder` 回写 `DialogueSlots`。`memory`/`redis` 两种存储恢复与会话隔离仍由既有 `SessionStore` 实现与 `SessionStoreTest` 覆盖（未改）。
- [x] 2.3 新增 `AuthorizingAgentTool`（规划期名 `AuthorizingToolWrapper`）：`READ_ONLY` 放行、`WRITE` 必须在 `allowedTools` 显式出现否则抛 `ToolNotAllowedException`；补单测覆盖两侧
  - 落地：`.../dialogue/AuthorizingAgentTool.java`，实现 `io.agentscope.core.tool.AgentTool`；参数 schema 由 `inputType()` 的 record 组件反射生成（不声明 `required`，必填交给工具自身校验，否则 AgentScope 会先抛英文参数校验错）。
  - 被拒与失败不再抛给 agent，而是回一条中文 `ToolResultBlock.error` 并记进 `ToolRunRecorder`，由运行时统一给用户文案；同一「工具+入参」在一次请求内只真正执行一次。
  - 单测：`AuthorizingAgentToolTest` 6 项通过（READ_ONLY 放行、WRITE 未授权拒绝、已授权可执行、被拒不执行、幂等去重、schema 由 record 生成）。
- [x] 2.4 纯文本通道兜底：模型输出无工具调用但有文本时返回自然回答，文本为空时走降级；补单测（模仿 mock 通道）
  - 落地：`.../dialogue/AssistantTextResolver.java` 取最后一条助手消息的非空文本，空/仅工具调用时返回 `Optional.empty()`；运行时在末尾把空回答转 `DEGRADED`。
  - 单测：`AssistantTextResolverTest` 5 项通过（mock 纯文本原样保留、空白视为无回答、仅工具调用无回答、取最后一条、空历史）。

## 3. 运行时替换

- [x] 3.1 新增 `AgentScopeDialogueRuntime`（`@Primary`）：注册且仅注册 `rdmp_requirement_create/query/approve` 三个工具，`maxRounds` 映射为迭代上限且不超过 `AgentRequest.HARD_MAX_ROUNDS`
  - 落地：`.../dialogue/AgentScopeDialogueRuntime.java`，每次请求构建一个 `ReActAgent`（`model=AgentScopeModelAdapter`、`toolkit` 只挂三件、`maxIters=min(maxRounds,16)`、`sysPrompt=DialoguePersona.systemPrompt`），历史来自 `SessionStore`。
- [x] 3.2 四条出口全部接到既有文案层：自然回答（`UserFacingText`/自然语言）、澄清（只列必需字段 + 已记下的信息）、需授权、降级（含追踪号），断言无内部术语外泄
  - 出口优先级：被拒（需授权）→ 执行成功（结论/依据/下一步）→ 缺必填（澄清，字段取 `ToolFieldPolicy`）→ 自然回答 → 降级。
  - 单测：`AgentScopeDialogueRuntimeTest` 6 项通过（自然回答、需授权、查询成功、缺标题澄清、通道异常降级、空回答降级），并逐条断言 `DialoguePersona.forbiddenTerms()` 不外泄、steps ≤5 条且每条 ≤20 字。
- [x] 3.3 删除 `RequirementDialogueRuntime`、`LlmToolCallPlanner` 及其单测（`RequirementDialogueRuntimeTest`、`LlmToolCallPlannerTest`），清理随之失效的 `DialogueExchange`/`DialogueSlots` 引用点
  - 落地：4 个文件已删除；`DialogueExchange`/`DialogueSlots` 仍被控制器与新运行时使用（槽位回写机制保留），无失效引用。
- [x] 3.4 迁移 `DialogueMemoryIntegrationTest` 的三轮对话断言到新运行时：标题继承、只追问必需字段、写操作需授权、回复无模板措辞
  - 落地：测试从 `rdmp` 包迁到 `dialogue` 包并改为按用户输入分支的 mock（ReActAgent 一轮内会多次调模型，不能用全局调用序号）；断言：第 1 轮只追问「需求标题」且 `create` 零调用、第 2 轮创建成功且只调一次、第 3 轮自然回答。
- [x] 3.5 `mvn -B -pl echannel-agent-app -am test` 全绿，确认删除旧运行时未留下失效引用
  - 结果：app 模块 76 项全绿（基线 81 项：删掉 `RequirementDialogueRuntimeTest`、`LlmToolCallPlannerTest` 两个旧测试类，新增 5 个测试类 24 项）。

## 4. 响应契约

- [x] 4.1 `AgentReply` 增加 `status`、`steps`、`clarification` 组件，同时保留 8 参构造器（默认 `COMPLETED`/空列表/null），使既有构造点不改
  - 落地：`AgentReply` 变 11 参 record，显式保留 8 参构造器；8 参路径的默认状态取 `degraded ? DEGRADED : COMPLETED`（比"一律 COMPLETED"更符合语义，且旧构造点仍不改）。
- [x] 4.2 新增 `TurnStatus` 枚举与 `clarification` record（`fields` 用中文名 + `prompt` 一句话）；`ChatResponse` 增加三字段并对 `null` 不输出
  - 落地：`core/runtime/TurnStatus.java`、`core/runtime/Clarification.java`；`ChatResponse` 变 12 参并保留 9 参构造器。
  - 偏差：未加全局 `NON_NULL`（会连带影响其他接口的空字段语义）；`clarification` 不需要时输出 `null`，符合 spec 的「缺省或为空」。
- [x] 4.3 `ChatController` 映射：成功 → `COMPLETED`、追问 → `NEEDS_CLARIFICATION`、降级 → `DEGRADED`；`steps` 为中文动作摘要（≤5 条、每条 ≤20 字）
  - 落地：控制器原样透传 `reply.status()/steps()/clarification()`；摘要由运行时 `steps(...)` 生成并截断，四类出口分别为「理解你的需求/组织回答」「理解你的需求/新增需求/整理结果」「理解你的需求/需要确认需求标题」「理解你的需求/未能完成，已给出可操作提示」。
- [x] 4.4 `ChatControllerTest` 断言旧字段名与语义不变、新字段可缺省、三类阶段各一例
  - 落地：新增 3 项（澄清阶段透传、旧 8 参构造 → COMPLETED 且 steps 空/clarification 为 null、降级 → DEGRADED），连原 3 项共 6 项全绿。

## 5. 前端

- [x] 5.1 `ChatPanel.vue` 可选展示 `steps` 与 `clarification`（字段缺失即不渲染），不破坏现有气泡布局
  - 落地：气泡内新增「待补充」标签、`.steps` 有序列表、`待确认：…` 提示条，全部以 `v-if` 绑定可选字段。
- [x] 5.2 静态演示页 `echannel-agent-app/src/main/resources/static/index.html` 同步同一展示逻辑
  - 落地：`appendMessage` 里同样按 `meta.steps` / `meta.clarification.fields` / `meta.status` 条件渲染，新增 `.steps` 样式。
- [x] 5.3 `npm run typecheck` 与 `npm run build` 通过
  - 结果：`vue-tsc --noEmit` 无输出（通过）；`npm run build` 成功（dist 产出 index-DTGRxhdT.js 1.07MB，仅有既往的 chunk 体积告警）。

## 6. 文档

- [x] 6.1 `README.md` 更新对话运行时与依赖说明（含 AgentScope 版本与构建前置）
  - 结果：能力表「AgentScope 适配」改为已接入并写明 `ReActAgent` / `AgentScopeModelAdapter` / `AuthorizingAgentTool` / `2.0.5` / Jackson 2×3 并存；新增「对话链路」「记忆」「构建前置」三条，构建前置指向 `design.md` Risks 第 1 条。
- [x] 6.2 `spec.md` 中对话运行时相关段落与新契约对齐（`status/steps/clarification`）
  - 结果：§7.1 链路改为 `ChatController → AgentScopeDialogueRuntime → AgentScopeModelAdapter → GuardedModelGateway`；FR-AG-01/10/11、P-01/P-02/P-05/P-11 补「处理状态」口径；能力矩阵「多轮思考步骤」「结构化澄清」改为已实现；§10.4 叙事同步。

## 7. 集成验证

- [x] 7.1 `mvn test` 全模块通过（core/model/app/rdmp/gateway），确认契约改动未掩盖回归
  - 结果：`mvn -B test`（带 `%TEMP%\agentscope-spike\settings-central.xml`）BUILD SUCCESS，app 76 / rdmp 16 / gateway 9（连同 config/core/model 共 141 项，0 失败 0 错误）；提示词补充「工具使用」约束后再跑一次仍全绿。
- [x] 7.2 mock profile 三段对话：「你能做什么？」「帮我建一条需求」「查询需求」→ 自然回答、只追问必需字段、无内部术语、`status` 取值正确
  - 结果：新 jar 起 18081 端口（`--agent.model.provider=mock`），三段对话均 `status=COMPLETED`、`degraded=false`、`actions=[]`、`steps` 为两条中文动作。
  - 已知边界：mock 通道不产生 tool_call，因此「只追问必需字段」与澄清分支在 mock 下不会被触发；且 mock 输出按设计固定带 `[MOCK] 模型通道为本地模拟…` 标识（`MockRawModelGateway` 注释即写明「禁止用于任何验收结论」），故「无内部术语」只在 newland 下成立，见 7.3。
- [x] 7.3 newland profile 三段对话（内网模型可达时）：同上，并确认写操作仍需授权
  - 结果：`172.32.150.226:4000` / `newland-coding`，18082 端口新 jar 实测四轮。
  - 「你好，你是做什么的？能帮我处理哪些事？」→ `COMPLETED`，自我介绍为「电子渠道 Agent 能力底座演示助手」，按查询/创建/审批分点说明并给出下一步，禁用词自检（`ToolNotAllowed`/`allowedTools`/`rdmp_requirement`/`MOCK` 等）零命中。
  - 「帮我建一个需求」（授权 `rdmp_requirement_create`）→ `NEEDS_CLARIFICATION`，`clarification.fields=["需求标题"]`，`prompt=请补充需求标题，我再继续。`，`steps=理解你的需求 / 需要确认需求标题`，`actions=[]`，未写入。
  - **修复项**：首轮实测该句返回 `COMPLETED` + 自然追问、`clarification` 为空，违反 `chat-response-traceability` 的「需要补充信息」场景。原因是模型不调用工具时运行时拿不到 `slots.tool()`，澄清分支无从触发；已在 `DialoguePersona.systemPrompt` 补「【工具使用】…即使必填项还不齐，也先调用工具，由工具提示缺什么」硬约束，模型随即改为先调工具，澄清链路恢复。
  - 「标题叫「运行时澄清验证-可忽略」」（同会话）→ `COMPLETED`，创建 `REQ-20261223-0014`（id=57, DRAFT），`已记下的信息：需求标题=…`，跨轮槽位继承生效。
  - 「帮我查一下待处理的需求」（只读）→ `COMPLETED`，`actions` 1 条，给出结论/依据/下一步/已记下的信息；`steps=理解你的需求 / 查询需求 / 整理结果`。
  - 未授权写操作（`allowedTools=[]` 且要求建需求）→ `DEGRADED`、`degradeReason=需要授权`、`actions=[]`，文案为中文可执行的授权提示，无内部措辞。
  - 注意：`allowedTools` 必须使用工具目录里的名字（`/api/v1/admin/tools` 返回的 `rdmp_requirement_create` 等），写成业务别名（如 `rdmp.createRequirement`）会被判为未授权。
- [x] 7.4 跑 `scripts/e2e-smoke.ps1` 与 `scripts/smoke-rdmp.sh`（rdmp `:8084` 就绪），确认旧字段零变更、冒烟无回归
  - 结果：`e2e-smoke.ps1`（`AGENT_BASE=http://127.0.0.1:18081`，mock）8 段全过、`smoke passed`；`smoke-rdmp.sh`（Git bash，rdmp `:8084`）`PASS=26 FAIL=0`，连跑两次均通过。
  - 旧字段零变更：响应仍含 `text/evidence/confidence/actions/usage/degraded/degradeReason`，`status/steps/clarification` 为纯增量。
  - 已知边界：`e2e-smoke.ps1` 第 5 步断言回复回显 `138****5678`、第 8 步断言 `connection pool` 命中，均绑定 mock 回显行为，newland 下必然失败，属脚本设计而非回归；如需真实模型冒烟，应另写针对 `status/steps/clarification` 的断言脚本。

## Workflow follow-up

- 归档前跑 `openspec validate agentscope-qa-runtime --strict`。
- 归档时先同步增量到主规格再移动目录：新建 `chat-response-traceability`，并覆盖 `agent-dialogue-memory-reasoning`（含修正「有界循环思考」的终止原因/思考轮次/待确认清单旧口径）与 `rdmp-dialogue-tool-calling`。
- 私服代理若未落地，本变更停在任务 1.1，阻塞原因与运维跟进事项记录在 `design.md` 的 Risks 第 1 条。
- 落地提交：`0175673 feat(app): 对话运行时切换为 AgentScope 并补齐响应阶段字段`（117 文件；同批包含本变更代码、前端、文档与三份归档目录）。
- 归档后修订：`openspec/specs/agent-dialogue-memory-reasoning`「幻觉工具名仍被拒绝」场景由「不在 6 工具目录内」改为「不在当前对话工具目录内」，去掉会随工具数量变化而过期的数字，`openspec validate --specs --strict` 7/7 通过。

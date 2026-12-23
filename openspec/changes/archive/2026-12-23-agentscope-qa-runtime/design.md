# Design

## Context

当前 `/api/v1/chat` 的骨架是：`ChatController` 组 `AgentRequest` → `RequirementDialogueRuntime`（`@Primary`）在一次请求内 for 循环「规划 → 校验 → 执行」→ 返回 `AgentReply` → `ChatResponse`。规划器 `LlmToolCallPlanner` 用一段自写提示词要求模型输出 `{"tool":..., "arguments":..., "answer":...}` 的单对象 JSON；槽位存在 `DialogueSlots` 并随 `SessionData.attributes` 持久化（memory / redis 两种 `SessionStore`）。

已确认的事实（本轮实测）：

- `io.agentscope:agentscope-core:2.0.5` 在 Maven Central 可得（2.1.0-beta2 为预览版）。其 POM 依赖：`reactor-core 3.8.2`、`jackson-databind 2.21.1`、`slf4j-api 2.0.17`、`io.modelcontextprotocol.sdk:mcp 0.17.2`、`victools jsonschema 4.38.0`。
- 本项目 Spring Boot 4.0.8 托管 `jackson-bom 3.1.5`（Jackson 3，包名 `tools.jackson`）与 `reactor-bom 2025.0.7`；本项目代码目前仍在用 Jackson 2（`com.fasterxml.jackson`）解析模型 JSON。
- 内网私服 `http://artifact.nc.rdcloud.4c.hq.cmcc:80/artifactory/echannel_virtual` 在探测时主机不可达（连一个必然存在的 spring-boot POM 都连不上），本地仓库也没有 `io/agentscope`，因此「私服是否代理 io.agentscope」仍未验证。

## Goals / Non-Goals

- Goal：把多轮「理解—决策—执行—复核」交给 AgentScope 运行时承载，保留现有对外行为（自然回答、只追问必需字段、写操作需授权、守门不旁路）。
- Goal：给响应补 `status` / `steps` / `clarification` 三个可选字段，让多轮进展可见。
- Non-Goal：不改工具目录（仍是 `rdmp_requirement_create/query/approve`）、不改 RDMP 侧接口、不引入 AgentScope 的服务端/Studio 组件、不做流式输出。

## Decisions

### D1 依赖引入与版本治理

- 只引 `io.agentscope:agentscope-core`（版本属性 `agentscope.version=2.0.5`），在父 POM `dependencyManagement` 里显式锁定 `reactor-core`（跟随 Boot 的 `reactor-bom 2025.0.7`）与 `jackson-databind/jackson-annotations/jackson-datatype-jsr310`（保持项目现有 2.x 线，不升到 AgentScope 声明的 2.21.1，避免把整条 Jackson 2 链顶高）。
- Jackson 3 与 Jackson 2 是不同坐标，可共存；但必须验证 `tools.jackson`（Boot 4 默认）与 `com.fasterxml.jackson`（AgentScope）同时存在时无类加载冲突。
- 依赖可用性是**前置门槛**：先做 spike——在私服可用时跑 `mvn dependency:get -Dartifact=io.agentscope:agentscope-core:2.0.5`。私服不代理时，方案 B 是让运维加代理；方案 C（离线）不在本变更内实施，会明确记为阻塞。

### D2 模型适配器，不给运行时直连模型的入口

- 实现一个 `AgentScopeModelAdapter`（实现 AgentScope 的 model 抽象），内部只调 `GuardedModelGateway`（现有 `RawModelGateway` 语义），不引 `agentscope-anthropic` / `agentscope-dashscope` 扩展。
- 该适配器负责：把 AgentScope 的消息列表转成现有 `ModelMessage`、把响应转回、把异常映射成 `ModelInvocationException`（保持「通道异常即降级」的既有行为）。
- 守门（出网内容检查、手机号/密钥脱敏、审计 `model.chat`）保留在网关层，适配器不复制这些逻辑。

### D3 运行时替换边界

- 删除 `RequirementDialogueRuntime` 与 `LlmToolCallPlanner`（用户已选择「直接替换」，不保留双运行时、不做运行时开关）。
- 新建 `AgentScopeDialogueRuntime`（`@Primary`）：
  - 用 AgentScope 的 agent 承载「理解—决策—执行—复核」循环，`maxRounds` 映射为该 agent 的最大迭代次数（上限仍取 `AgentRequest.HARD_MAX_ROUNDS`）。
  - 工具通过 AgentScope 的工具注册机制挂上，工具实现直接复用现有 `rdmp` 三个 `AgentTool`；模型看到的是 AgentScope 生成的工具 schema，不再由 `LlmToolCallPlanner` 手写提示词。
  - 无工具可调用时直接产出自然回答（沿用已归档的「无工具意图时自然回答」行为），不回到澄清模板。
- 记忆：**不启用 AgentScope 自带持久化**。原因是 2.0.5 的 `ReActAgent.Builder` 没有可注入 `Memory` 的入口，只有 `stateStore`，记忆由 `AgentState` 承载；运行时改为每轮从 `SessionStore` 取最近 `historyRounds × 2` 条消息折成 `Msg` 交给 agent，工具入参经 `ToolRunRecorder` 回写 `DialogueSlots`。这样 `memory`/`redis` 两种存储、v1 格式兼容、会话隔离全部沿用既有实现与测试。
- 实施期发现（2026-12-23）：`io.agentscope.core.memory.Memory` 在 2.0.5 已整体 `@Deprecated`（"标记为待删除"），官方方向是 `AgentStateStore` + `StateBackedMemory`。规划期的 `SessionMemoryAdapter implements Memory` 写完并通过 5 项单测后，`javap` 核对发现**没有任何注入点**，属无消费者代码，已连同单测删除。若将来要用 AgentScope 原生状态持久化，迁移路径是：实现 `AgentStateStore`（`save/get/exists/delete/listSessionIds`）把序列化后的状态块落到 `SessionData.attributes`，再交给 `StateBackedMemory`。
- `DialogueExchange` 机制保留：`ChatController` 仍在请求结束后把槽位写回会话，只是写入方从 `RequirementDialogueRuntime` 换成新运行时。
- 实施期发现（2026-12-23，newland 实测）：结构化澄清依赖「agent 真的调用了工具」——运行时通过 `ToolRunRecorder` 拿工具名，再按 `ToolFieldPolicy` 算缺项。若模型选择「直接口头追问」而不调工具，就退回纯文本回答，`clarification` 为空，违反 `chat-response-traceability` 的「需要补充信息」场景。修法是提示词硬约束（`DialoguePersona.systemPrompt` 的【工具使用】：必填不齐也要先调工具，由工具提示缺什么），不引回规则式意图识别；实测改后模型改为先调工具，`status=NEEDS_CLARIFICATION`、`clarification.fields=["需求标题"]` 均正确。**代价**：这类请求多一次模型往返与一次注定失败的工具有效调用（失败不入库，只记 `ToolRunRecorder`）。

### D4 授权边界由一个包装器统一防守

- AgentScope 的工具调用前统一经过 `AuthorizingAgentTool`（规划期名 `AuthorizingToolWrapper`，落地时按仓库"适配器/包装器"命名习惯改为前者）：`READ_ONLY` 直接放行；`WRITE` 必须在请求的 `allowedTools` 里显式出现，否则抛 `ToolNotAllowedException`，由运行时映射为「需要授权」的降级回复。参数 schema 由工具 `inputType()` 的 record 组件反射生成，不再手工维护。
- 这层包装是唯一授权点，避免「AgentScope 内部多步决策各自判断」导致边界漂移；同时保证工具目录白名单（3 个）在注册阶段就固定。

### D5 响应契约：可选字段、旧构造点不改

- `AgentReply` 增加 `status`、`steps`、`clarification` 三个组件，但保留原 8 参构造器（委托到新构造器，新字段取默认值 `COMPLETED` / 空列表 / null），使现有构造点无需全量改写。
- `ChatResponse` 同样加三个字段；JSON 序列化时 `null` 字段不输出（`@JsonInclude(NON_NULL)` 或等价配置），保证旧客户端看到的结构不变。
- 新增枚举 `TurnStatus { IN_PROGRESS, NEEDS_CLARIFICATION, COMPLETED, DEGRADED }`；`clarification` 用 record（`fields` + `prompt`），字段名复用 `UserFacingText.fieldLabel` 的中文名，避免再出现内部键名。
- 映射规则：执行成功 → `COMPLETED`；追问 → `NEEDS_CLARIFICATION`；降级 → `DEGRADED`；一轮内还在跑（仅内部可见，最终响应不返回 `IN_PROGRESS`，除非达到 `maxRounds` 仍未收敛）。

### D6 无运行时开关，回滚靠版本控制

用户选择「直接替换」，因此**不做**运行时开关。回滚手段是 git revert 到上一提交；代价是线上无法只关掉新运行时。这个取舍写进 Risks，并在上线前用 mock + newland 双 profile 各跑一遍三段对话作为放行门槛。

### D7 mock 通道与纯文本兜底

现有 mock 通道返回纯文本（非 JSON）。AgentScope 下模型输出不合法工具调用时，必须仍然给出自然回答而不是异常：适配器把「无工具调用 + 有文本」视为最终回答；若文本为空则走降级文案。

### D8 测试与验证

- 单测：`AgentScopeModelAdapter`（消息转换、异常映射）、`AuthorizingAgentTool`（READ_ONLY 放行 / WRITE 未授权拒绝）、`AssistantTextResolver`（纯文本兜底）、`ToolRunRecorder`（被拒/成功/失败记录与去重）、`UserFacingText`（内部原因到中文文案）、`TurnStatus` 映射（成功/追问/降级各一例）。规划期的 `SessionMemoryAdapter` 单测随该类一并删除。
- 集成：`DialogueMemoryIntegrationTest` 已从 `rdmp` 包迁到 `dialogue` 包并按用户输入分支重写（`ReActAgent` 一轮内会多次调模型，不能再按全局调用序号断言），仍断言：第 1 轮只追问「需求标题」且 `create` 零调用 → 第 2 轮创建成功且只调一次 → 第 3 轮自然回答。
- 契约：`ChatControllerTest` 断言新字段缺省规则与旧字段不变。
- 冒烟：`scripts/e2e-smoke.ps1`（mock profile）+ `scripts/smoke-rdmp.sh`（rdmp 就绪），并要求 newland profile 下三段对话通过。
- 前端：`ChatPanel.vue` 与静态页可选展示 `steps` 与 `clarification`；不展示时不报错（字段缺失即不渲染）。

## Risks

1. **私服不代理 `io.agentscope`**：流水线构建直接失败。缓解：D1 的 spike 先行，作为 tasks 的第一项；失败则本变更停在 spike 阶段，转运维加代理。**现状（2026-12-23）**：私服主机仍不可达，只能证明中央仓可得；CI 侧是否已代理未验证，上线前必须由运维确认，否则流水线会因本地仓缺失该构件而失败。
2. **Jackson 2 / 3 共存**：Boot 4 的 `tools.jackson` 与 AgentScope 的 `com.fasterxml.jackson` 同时上类路径，可能出现 `ObjectMapper` 版本错配。缓解：不升 AgentScope 声明的 2.21.1，锁在现有 2.x 线；spike 阶段跑一个「两边各序列化一次」的最小验证。
3. **Reactor 版本冲突**：`reactor-core 3.8.2` 与 Boot 的 `reactor-bom 2025.0.7` 需对齐，否则 `NoSuchMethodError` 常见于运行期。缓解：在 `dependencyManagement` 里以 Boot 的 BOM 为准。
4. **直接替换无开关**：新运行时出问题时只能回滚版本。缓解：放行门槛包含 mock + newland 双 profile 三段对话与两套冒烟脚本；上线窗口避开业务高峰。
5. **AgentScope 自带工具 schema 与现有参数绑定差异**：可能出现「必填字段判定不同」导致追问变多或变少。缓解：`AuthorizingAgentTool` 之外不加参数字面校验，改为 schema **不声明 `required`**，必填一律由工具自身校验并给出中文提示——否则 AgentScope 会在调用前抛出英文参数校验错，把内部措辞带到用户面前（实施期已踩到并修复）；追问/澄清由运行时按 `ToolFieldPolicy` 兜底，三段对话覆盖。
6. **响应新增字段影响前端**：旧前端不读没问题，但新字段若被误当必填会导致渲染异常。缓解：前端按可选字段处理，缺失即不渲染。
7. **结构化澄清依赖模型愿意先调工具**（实施期新识别）：模型若改为口头追问，`clarification` 会缺失。缓解见 D3 实施发现（提示词硬约束）；若要彻底不依赖模型，需再加一层确定性意图识别，本变更按「不加规则层」取舍接受该风险。

## Migration / Verification order

1. 依赖 spike：私服可用性 + Jackson 2/3 共存最小验证（不通过则停止）。
2. 适配层：`AgentScopeModelAdapter`、`AuthorizingAgentTool`（各自单测先行）；记忆改走运行时 `toMessages()`，不再有 `SessionMemoryAdapter`。
3. 运行时替换：`AgentScopeDialogueRuntime` 接入，删除 `RequirementDialogueRuntime`、`LlmToolCallPlanner` 及其单测，迁移集成测试。
4. 契约字段：`AgentReply` / `ChatResponse` 加可选字段 + 映射 + 控制器测试。
5. 前端可选展示 + 静态页同步。
6. 文档：README、`spec.md` 运行时描述。
7. 验证：`mvn test` 全绿 → mock 三段对话 → newland 三段对话 → `e2e-smoke.ps1` + `smoke-rdmp.sh`。以上 2026-12-23 已全部执行，结果记在 `tasks.md` 第 7 组。

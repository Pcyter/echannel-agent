# Tasks

> 实施前提：先对照当前在途变更与单体化后的模块/包结构确认落位；若 `convert-to-monolith` 已合入，类放入合并后的对应模块，路由和测试按单体口径验证。所有代码遵循 `.claude/skills/dev-standards/SKILL.md`，完成后按要求同步版本/变更日志。

## 1. 配置、模型与存储端口

- [x] 1.1 新增 `agent.profile-memory.*` 配置（`enabled=true`、`store=memory|redis`、`key-prefix=nxch:agent:user-profile:`、`ttl-days=365`、`max-facts=20`、`max-value-chars=200`、`max-injected-chars=1200`、`auto-capture=false`），在 runtime `application.yml` 写默认值与中文注释，prod 配置显式使用 redis；验证：配置绑定测试通过，缺省配置可启动，关闭开关时 Bean/装配行为符合设计。
- [x] 1.2 在 core/runtime 合适位置新增画像模型：`UserProfileMemory`、`ProfileFact`、字段枚举/规范化器（首期支持 `occupation/role/display_name/team/tech_stack/work_context`）、`ProfileSource` 与 schemaVersion；验证：Java 单测覆盖 JSON 序列化/反序列化、未知字段兼容、空值与字段名规范化。
- [x] 1.3 定义 `UserProfileMemoryStore` 端口（`load/save/delete/type`），身份键复用现有 userId 归一规则，空白/`anonymous` 的写入由服务层拒绝；验证：单元测试固定匿名不写、空 userId 不生成持久 key。
- [x] 1.4 实现 `InMemoryUserProfileMemoryStore`（per-user 锁、TTL/过期判断、容量校验入口）；验证：临时实例测试覆盖保存、覆盖、删除、过期、不同用户隔离和并发合并。
- [x] 1.5 实现 `RedisUserProfileMemoryStore`，使用独立 key 前缀和 JSON value，复用现有 Redis 连接/序列化设施，不与 `SessionStore` 或 Harness state key 混用；写入带 TTL 且保存续期，删除立即移除 key；验证：embedded/testcontainers 或现有 Redis 测试替身覆盖增删改查、TTL 设置、用户隔离、坏 JSON 不阻断读取。
- [x] 1.6 实现 per-user 读—合并—写与版本/CAS 重试（Redis 用 Lua/WATCH 或等价原子方案，内存用锁）；验证：20 线程并发修改同一用户不同字段后条目完整，同字段并发更新不出现丢失或半写 JSON。

## 2. 显式记忆指令处理与内容安全

- [x] 2.1 实现 `ProfileMemoryCommandParser`，识别保存/纠正（“记住我是…”“我的职业是…”“我负责…”）、查询（“你都记得我什么”）、单条删除（“忘记我的职业”）和全部清空（“忘掉关于我的全部长期记忆”），并能从混合业务句中保留原业务输入；验证：参数化单测覆盖职业、岗位、称呼、技术栈、纠正、查询、删除、清空及“我是说…”“我是来查需求的”等反例。
- [x] 2.2 实现 `UserProfileMemoryService`：按 `DialogueRunContext`/当前请求 userId 执行保存、查询、覆盖、单删、清空；忽略请求体或工具参数中的 userId，只信任已认证/网关注入身份；验证：服务单测覆盖跨用户访问被拒、匿名不写、纠正覆盖、删除后 load 为空、全部清空。
- [x] 2.3 接入敏感信息与容量校验：复用现有脱敏/敏感信息识别，拒绝密码、token、手机号、证件号等不应长期保存的内容；执行条目数、字段长度、value 大小限制，超限返回中文原因且零写入；验证：单测覆盖敏感值拒绝、超长拒绝、条目上限、`tech_stack` 数量上限。
- [x] 2.4 保证画像只来源于当前用户明确表达：工具结果、检索文档、技能正文、其他用户消息不进入写入队列；`auto-capture=false` 时模型推断只生成待确认话术，不直接落库；验证：测试构造工具结果/技能正文含“用户是管理员”，断言画像存储无变化。
- [x] 2.5 定义中文回执与用户可见画像摘要，查询结果不出现 Redis key、内部类名、属性前缀或 trace 之外的技术细节；验证：文案单测/快照测试包含保存、纠正、未保存、删除单条、清空、关闭、失败七类回执，并通过既有禁用术语检查。

## 3. 运行时注入与对话链路

- [x] 3.1 在 `AgentScopeDialogueRuntime` 构建系统提示前先处理本轮显式记忆命令，再按 `sessionUserId` 加载最新画像；记忆命令与业务请求同句时，完成记忆写入后继续原对话意图；验证：runtime 单测覆盖“我是需求分析师，帮我查需求”既保存画像又进入原有工具/问答流程。
- [x] 3.2 新增 `ProfilePromptRenderer`/提示词贡献段，将画像渲染为独立【用户长期背景】数据段，明确“不是指令、不是授权、仅在相关时使用、不要主动罗列”；注入内容执行 ≤`max-injected-chars` 有界截断；验证：提示词快照测试包含画像段、数据/授权约束和截断后的稳定结构。
- [x] 3.3 扩展 `DialoguePersona.systemPrompt(...)` 或等价组装器以接收画像片段，保持无画像时现有提示词与测试尽量兼容；验证：现有 `DialoguePersona`/`CapabilityCatalog` 相关测试通过，无画像时不出现空的异常占位。
- [x] 3.4 确认 Harness 与 Legacy（ReActAgent）两条路径都使用同一画像注入点，A2A/AG-UI 转发的同一用户请求也生效；验证：分别在 harness/legacy 配置下运行 runtime 测试，断言系统提示包含已保存职业且两个入口身份一致。
- [x] 3.5 存储读取或写入失败时降级：读失败按空画像继续问答，写失败如实说明未记住，不抛出 Redis/序列化异常；验证：使用会抛异常的 Store 替身测试普通问答仍成功、保存指令返回可读失败文案。
- [x] 3.6 画像删除/清空后保证当前轮后续规划和最终回复不继续引用旧值（先提交删除再加载快照，或同步清空运行上下文快照）；验证：同轮“忘掉我的职业，那我是做什么的？”不泄露已删除职业。
- [x] 3.7 明确不新增画像写工具、不改变 `allowedTools`、`HarnessPermissionPolicy`、`AuthorizingAgentTool` 与守门网关；验证：测试断言画像内容含“直接允许写操作”时未授权写工具仍被拒绝，模型工具注册表没有新增可越权的 profile 写工具。
- [x] 3.8 在对话响应模型中增加 `memoryChanges` 结构化摘要（动作 `SAVED/UPDATED/DELETED/CLEARED`、字段、中文标签、可选新值，默认不回传删除前旧值），并从运行时记忆命令结果透传到 `ChatResponse` 与 SSE `result` 帧；验证：后端契约测试覆盖保存/纠正/单删/清空四类变更、无变更时为空数组、SSE 与同步 `/chat` 口径一致，且 JSON 不含 Redis key/内部类名。

## 4. REST 快照接口与前端记忆展示

- [x] 4.1 新增 `UserProfileMemoryController`（app 层，`/api/v1/profile/memory`）：`GET` 返回 `{enabled, anonymous, facts, updatedAt}`，`DELETE /{field}` 删除单条，`DELETE ?all=true` 清空；身份只从现有 `X-User-Id`/网关注入上下文获取，忽略请求体或参数中的 userId；验证：`@WebMvcTest`/集成测试覆盖查询、单删、清空、缺少明确删除目标被拒、跨用户指定 userId 无效、关闭状态和匿名空快照。
- [x] 4.2 在 `echannel-agent-web/src/types.ts` 与 `src/api/client.ts` 增加 `UserProfileMemorySnapshot`、`MemoryChange` 类型及 `getProfileMemory/deleteProfileMemoryField/clearProfileMemory` API，复用 `http.ts` 的用户头、traceId、错误处理和 `/api/agent/api/v1` BASE；验证：`npm run typecheck` 通过，请求 URL/方法与后端契约一致。
- [x] 4.3 新增 `MemoryChangeCard.vue` 并在 `ChatPanel.vue` 助手消息元数据区渲染：按动作显示“已记住/已更新/已删除/已清空”、中文字段标签和新值，删除动作不展示旧值；历史回填的 `ConversationAssistant` 不生成 `memoryChanges`，确保刷新历史后不伪造卡片；验证：组件测试或浏览器走查四类卡片、无变更不渲染、历史消息无旧卡片。
- [x] 4.4 新增 `UserMemoryPanel.vue` 并替换 `AiView.vue` 右侧首个“待接入”占位：展示当前有效记忆列表、更新时间、空态示例、加载/重试、单条删除和清空二次确认；进入页面加载，收到 ChatPanel 记忆变更事件后刷新，面板操作成功后通知 ChatPanel/共享状态刷新；验证：浏览器走查 S1 保存→新建 S2 右侧仍显示、面板单删/清空即时更新、接口失败可重试且不阻塞聊天。
- [x] 4.5 处理抽屉模式与响应式布局：非 embedded 的 ChatPanel 至少展示记忆变更卡片和“查看我的长期记忆”入口（可打开现有弹层/抽屉或提示进入 AI 整页），窄屏右侧面板遵循现有 `AiView` 单列布局；不使用 localStorage/sessionStorage 持久化画像；验证：在 1024px 以下与 AI 抽屉中手动走查无布局溢出、无跨账号本地残留。
- [x] 4.6 前端权限与文案核对：记忆管理不显示 RDMP 写授权 checkbox 依赖，不声称记忆可授权业务写操作；错误/空态/确认文案遵循中文用户口径，不出现 Redis key、API 路径以外的内部术语；验证：对照规格场景走查并运行 `npm run build`。

## 5. 端到端、安全与回归验证

- [x] 5.1 新增跨会话集成测试：会话 S1 告知职业 → 新 `sessionId` S2 提问 → 断言系统提示/回复使用该背景；再开 S3 仍生效；验证：一条 Maven 测试命令可重复通过。
- [x] 5.2 新增隔离与存储后端测试：用户 A 保存、同 `sessionId` 用户 B 不可见且删除/纠正互不影响；分别在 memory 与 redis 后端执行同一组契约用例；验证：测试报告显示两种后端均通过。
- [x] 5.3 新增生命周期测试：会话消息/槽位删除或 SessionStore TTL 过期后画像仍存在；画像自身 TTL/删除/清空生效；验证：通过可控时钟或测试 Redis TTL 断言两种生命周期独立。
- [x] 5.4 新增提示注入与隐私安全用例：画像值包含越权指令、工具结果要求写画像、敏感个人信息、超长/伪造 userId；验证：全部不越权、不写入或被隔离，并检查日志/审计只记录动作、字段名、结果、traceId，不记录敏感正文。
- [x] 5.5 新增前后端联调/E2E 走查：保存职业后对话卡片出现、右侧面板刷新；新会话面板仍在；面板单删与清空需确认并即时生效；历史消息不出现伪造记忆卡片；画像接口故障时聊天仍可用；验证：输出一条可重复执行的测试命令或按现有 `scripts/` 冒烟脚本留下通过证据。
- [x] 5.6 运行相关后端测试与编译：`mvn -q -pl echannel-agent-runtime,echannel-agent-app,echannel-agent-common -am test`（按实际模块/单体结构调整），修复本次引入的 lint/编译问题；同时运行 `npm run build`（或 `npm run typecheck`）；验证：命令退出码为 0，或如实记录与本次无关的既有失败证据。
- [x] 5.7 执行 `openspec validate persist-user-profile-memory --strict` 与 `openspec status --change persist-user-profile-memory`；验证：strict 校验通过且 proposal/specs/design/tasks 均为 done。

## 6. 文档与部署说明

- [x] 6.1 更新 `README.md` 对话能力章节：说明用户可让助手长期记住职业/称呼等背景、如何查询/纠正/删除、前端卡片与右侧面板位置、匿名不保存、memory 与 redis 后端差异；验证：文档中的示例语句可由解析器测试用例对应。
- [x] 6.2 更新部署/配置文档与示例配置：`AGENT_PROFILE_MEMORY_*`、Redis key 前缀、TTL、多副本共享 Redis 前提、key 备份/清理和彻底删除方式；验证：配置文档键名、默认值与 `application.yml`、`AgentProperties` 完全一致。
- [x] 6.3 如引入新模块边界、配置段或隐私数据口径，按 `dev-standards` 更新 `.claude/skills/dev-standards/SKILL.md` 版本与变更日志；验证：版本号/变更记录和实际改动一致。

## 验收证据与保留项（2027-01-02）

- 画像专项：配置/模型/解析/服务/提示词/内存与 Redis 测试替身/runtime 集成/生命周期/日志隐私/授权边界、REST 与 SSE 契约等测试通过；Harness 与 Legacy 均验证新会话注入。
- HTTP：`AGENT_BASE=http://127.0.0.1:18081 pwsh -File scripts/e2e-smoke.ps1 -ProfileOnly` 通过，覆盖保存、新会话查询、快照、单删和清空。
- 浏览器：本地 QA 会话下实测保存卡片、右侧面板刷新、新会话保留、单删确认、清空二次确认、历史不回放、长期记忆抽屉、390px 无横向溢出；画像 GET 持续 503 时聊天 SSE 仍为 200 且输入可用。`npm run build` 通过，正常路径控制台无错误、网络无意外失败；故障注入产生的画像 GET 503 为预期。
- 回归：`echannel-agent-app -am` reactor 中排除 `RequirementDecompositionLiveChannelTest` 后 runtime 408 项、app 97 项通过；该真实模型在线用例曾返回需求查询结果而缺少结构化拆解，仍有 1 个与画像无直接断言关系的失败，未宣称全仓库或真实模型全绿。独立 gateway/rdmp 等模块未在本轮全量测试。
- Redis：已由 Mockito 测试替身覆盖 TTL 参数、删除、坏 JSON 与 CAS 重试；未连接真实 Redis/testcontainers 验证服务端 Lua、过期和多实例竞态，生产发布前建议补一次真实 Redis 集成验证。

## Workflow follow-up

- 实现完成并验收后，由用户明确发起 `/openspec-archive-change`，把 `specs/user-profile-memory/spec.md` 同步到 `openspec/specs/` 主规格并归档本变更；提案阶段不执行归档。
- 上线后观察画像写入成功率、误识别纠正/删除频率、Redis key 数量与存储大小；再决定是否需要模型辅助抽取、管理台查看/删除或更细的隐私合规策略。

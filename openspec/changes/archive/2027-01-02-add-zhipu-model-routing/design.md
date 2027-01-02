# Design

## Context

当前模型装配集中在 `echannel-agent-core` 的 `model` 包：`ModelGatewayConfig` 以 `@Primary` 注入唯一的 `GuardedModelGateway`，其内部包裹一个按 `agent.model.provider` 条件装配的 `RawModelGateway`（mock / dashscope / ollama / agnes / newland）。`ChatTurnOrchestrator` 与 `AgentScopeModelAdapter` 均只依赖 `ModelGateway` 接口。守门、脱敏与审计由 `GuardedModelGateway` 承担，开发规约 `P2-1` 要求模型必须经该网关出网。

管理端已有可复用骨架：前端 Vue 3 + Element Plus，侧栏入口由 `echannel-agent-web/src/home/modules.ts` 的 `NAV_ITEMS`（含 `adminOnly`）统一注册；app 侧 `/api/v1/admin/skills/**` 已实现 Bearer/内部 token + `ADMIN` 角色门禁（`AdminSkillsAuthFilter`、`GlobalSkillAdminService.requireAdmin`）与 `ApiResponse` 统一信封。`AdminController` 的 `/api/v1/admin/health/summary`、`/tools` 按 `ops-console-view` 规范保持只读。`echannel-agent-app` 无数据库依赖，模块边界约束 `core` 不依赖业务服务。

智谱开放平台 `https://open.bigmodel.cn/api/paas/v4` 与 DashScope、Kimi（Moonshot）、MiniMax 等主流平台同属 OpenAI 兼容 `/chat/completions` 协议；免费目录模型包括 `glm-4.7-flash`（200K 文本）、`glm-4.6v-flash`（128K 视觉）。

## Goals / Non-Goals

**Goals:**
- 在同一实例内并存 agnes、newland、zhipu 等通道，按请求级规则选路并有界降级，上层业务无需感知具体模型。
- 同协议新模型（智谱 GLM、Kimi、MiniMax、DeepSeek 等）通过管理界面配置即可热更新接入，无需编写新适配类或重启。
- 复用现有守门、超时、输出完整性与审计机制，不新建旁路；保留 `agent.model.provider` 单选模式一键回滚。

**Non-Goals:**
- 不引入用于意图识别的上层 LLM 分类模型（规则覆盖后再按审计数据评估）。
- 不实现按 Token 成本/配额的精细调度、不实现跨实例模型服务网格。
- 不实现图像/视频生成、Embedding、语音等非对话模态的管理（其协议与返回结构不同，属后续能力）。
- 不修改 `GuardedModelGateway` 的守门算法与会话存储。

## Decisions

### D1：路由层放在 `ModelGateway` 之下，而非编排层或 Agent 内部

新增 `RoutingModelGateway implements ModelGateway` 并设为 `@Primary`，持有已包 `GuardedModelGateway` 的候选通道快照，每次 `chat` / `streamChat` 调用由 `ModelRouter` 选出主候选与降级序列。

- 理由：`ChatTurnOrchestrator` 与 `AgentScopeModelAdapter` 已统一依赖 `ModelGateway`，改动面最小；每个候选各自过守门，审计的 `provider` 字段天然反映真实通道，满足 `P2-1`。
- 备选：在 `ChatTurnOrchestrator` 按意图分别注入多个网关 → 编排层耦合厂商、AgentScope 侧仍只有单一网关，易出现行为漂移，否决。
- 备选：让 Agent 通过工具自行切换模型 → 模型在 agent 装配时已固定，且不确定性与延迟高，否决。

### D2：规则路由为唯一决策机制，信号取自请求本身

`ModelRouter` 接口接收消息列表与可选 `RoutingContext`（由编排层传入的附件/任务提示），返回有序候选通道名。默认 `RuleBasedModelRouter` 按固定优先级判定：

1. 消息含 `ModelContentBlock.isImage()` → 视觉角色通道，只选声明 `supportsMultimodal()` 的候选；
2. 上下文标记为推理/工具调用/需求解构 → 推理角色通道（默认 `newland`）；
3. 其余纯文本 → 轻量角色通道（默认 `zhipu/glm-4.7-flash`）。

规则优先级、任务到通道的映射与降级链均走配置，不写死在代码里。路由阶段不发起任何大模型调用。

### D3：按协议族抽象适配器，而非按厂商建模

新增通用 `OpenAiCompatibleRawModelGateway implements RawModelGateway`，统一 `POST {base-url}/chat/completions`、`Authorization: Bearer`、`text` / `image_url` 内容块序列化；智谱、DashScope、Kimi、MiniMax、DeepSeek 及 vLLM/LiteLLM 代理均是它的配置实例。视觉能力由条目的 `supportsMultimodal` 开关声明，**不按 `glm-4.6v` 等模型名前缀硬编码**。连接/读取超时按 `model-channel-output-integrity` 要求可配置且有非零缺省值；缺凭证时抛 `ModelInvocationException`。

既有 `AgnesRawModelGateway`、`NewlandRawModelGateway` 保留为 Anthropic Messages 协议实例，共用 `AnthropicMessagesGateway` 模板；若后续需再接 Anthropic 兼容厂商，通过鉴权头风格（`x-api-key` / Bearer）与 `strictOutput` 开关配置化复用该模板，而不是新建子类。`OllamaRawModelGateway` 保持独立（`/api/chat` 协议不同）。

- 理由：新增模型只改配置不改代码，直接支撑管理界面的「新增接入」。
- 备选：照 `DashScopeRawModelGateway` 为每个厂商写一个 `XxxRawModelGateway` → 接入 Kimi、MiniMax 等都要发版，否决。

### D4：启动装配与运行时注册表共用同一套通道构造

`ModelGatewayConfig` 按 `agent.model.routing.enabled` 分流：

- 关闭 → 保持原单通道 `GuardedModelGateway`，`agent.model.provider` 语义逐字节不变；
- 开启 → 由 `ModelRegistry` 从「持久化模型配置 + profile 环境变量默认条目」构造各 `RawModelGateway`，逐个包成 `GuardedModelGateway`，发布不可变路由快照供 `RoutingModelGateway` 读取。

`AgentProperties.Model` 增加 `Routing` 配置记录，遵循 record + 构造绑定与缺省归一约定；新组件用 `@RequiredArgsConstructor`（`@Value` 标量与 HTTP 客户端构建属既有例外，类注释留痕）。

### D5：有界降级与流式约束

`RoutingModelGateway` 对候选序列串行尝试：首选通道抛 `ModelInvocationException` / `ModelOutputIncompleteException` 或超时后，最多切换一次降级通道；降级成功返回其 `ModelResponse`，全部失败则抛最后的异常，交由既有异常处理器按 `DEGRADED` 口径输出。流式路径在首个 `onDelta` 回调发出之前允许切换，一旦已向用户输出增量则不再重试切换。

### D6：热更新采用不可变快照 + 原子替换

每轮 `chat` / `streamChat` 入口先取一次当前 `RoutingSnapshot` 引用，整轮（含工具循环内的多次模型调用或按设计固定一次）都基于该快照选路；管理端保存成功后，服务先构造并校验新通道，再一次性替换 `AtomicReference<RoutingSnapshot>`。替换期间在途请求仍持有旧快照自然完成。新快照构建失败时保留旧快照并返回可诊断错误，配置状态标注「未生效」。

- 理由：无锁读、无请求中断，且避免 `AgentScopeModelAdapter` 在工具循环中途换模型导致上下文错乱。

### D7：管理 API 与鉴权复用既有管理员范式

新增 `/api/v1/admin/models` 控制器与 DTO（放 `echannel-agent-app` 的 `dto` 包），覆盖列表、新增、修改、删除、启停、连通性测试与路由角色配置。将 `AdminSkillsAuthFilter` 的拦截路径扩展为 `/api/v1/admin/skills/**` 与 `/api/v1/admin/models/**`，角色门禁沿用 `requireAdmin`（ADMIN 与可信 INTERNAL 放行，USER 拒绝 1016），写操作记录操作者、动作、结果与追踪号审计。

### D8：持久化与凭证保护

配置持久化到挂载卷中的本地 JSON 文件（容器默认 `/app/data/model-config/model-config.json`），采用临时文件 + 原子移动写入；启动时加载，文件损坏或缺失则回退 profile/环境变量配置并记录错误。app 以可写方式挂载 `model-config` 卷，runtime 以只读方式挂载同一路径；runtime 每轮取快照时按文件修改时间与大小惰性重载，使独立 runtime 进程也能在不重启的情况下使用 app 保存的新配置。凭证字段仅接受写入：列表、详情与审计只输出「已配置」或掩码尾号，更新时留空保留原值；优先支持在配置中引用环境变量名（如 `${ZHIPU_API_KEY}`），由容器注入实际值，避免明文落盘。多副本部署须共享同一配置卷或改由 rdmp 数据库托管（列为后续）。

### D9：管理界面与只读运维台隔离

新增 `adminOnly` 视图「模型管理」（`?view=models`，`ModelsView.vue` + `src/api/models.ts`），位于侧栏「运维台」与「用户管理」之间，使用统一 HTTP 出口与视觉变量。表单管理协议、端点、模型标识、鉴权方式、超时、视觉开关、路由角色、启停，并提供测试连接按钮；请求失败如实提示不造数。`StatusView.vue` 与 `ops-console-view` 规范不变，运维台仍为纯只读。

## Risks / Trade-offs

- [规则覆盖不到的模糊意图被分到轻量通道] → 默认推理类任务优先 `newland`，轻量通道只承接明确简单任务与降级；上线后按审计日志中 `provider` 与反馈校准规则，再评估 LLM 识别路由。
- [凭证落盘与多副本一致性] → 优先环境变量引用 + 掩码回显，配置文件仅存非敏感字段与引用名；多副本共享卷或迁库作为后续，当前生产默认单副本。
- [热更新引发在途请求行为差异] → 不可变快照保证在途请求沿用旧路由，新请求立即用新路由；管理界面明确提示「已生效/未生效」状态。
- [降级导致回答风格变化] → 仅在首选通道失败时发生，沿用 `degraded` 状态与用户文案，不暴露通道名；审计保留首选失败与降级成功两条记录。
- [智谱免费目录模型配额/限流或下线] → 端点、模型名与降级链全配置化，可在界面单点切到 agnes、Kimi 或 MiniMax；不把旗舰限时免费模型设为默认。

## Migration Plan

1. 合入配置与代码，默认 `agent.model.routing.enabled=false`，现有 `application-newland.yml` / `application-agnes.yml` 行为不变。
2. 建立持久化配置文件挂载卷与 `.env.docker.example` 的 `ZHIPU_API_KEY` 等变量；新增 `application-zhipu.yml` 验证智谱连通性、多模态与超时。
3. 测试环境开启路由，在管理界面录入智谱免费模型并核对含图、推理、降级路径命中率与热更新生效情况。
4. 生产灰度：小流量开启路由，观察 `DEGRADED` 比例与用量；异常时关闭 `routing.enabled` 立即回退单通道，或停用新配置条目回退上一快照。

## Open Questions

无。主规格 `web-console-shell` 的视图数量需在归档时结合并行变更（含「全局技能」）的最终侧栏一并同步；是否引入 LLM 识别路由为后续独立变更。

# Tasks

## 1. 配置契约与启动装配兼容

- [x] 1.1 在 `AgentProperties.Model` 增加 `Routing`（enabled、视觉/推理/轻量角色与降级映射、配置文件路径）记录并补齐缺省归一；验证 `AgentPropertiesBindingTest` 新增用例通过，`agent.model.provider` 缺省仍为 `mock`
- [x] 1.2 在 `echannel-agent-app`、`echannel-agent-runtime` 的 `application.yml` 增加 `agent.model.routing`（默认 `enabled: false`），新增 `application-zhipu.yml` 与 `.env.docker.example` 的 `ZHIPU_API_KEY` 等变量；验证 `docker-compose.yml` 变量引用一致且无硬编码密钥

## 2. 通用 OpenAI 兼容通道

- [x] 2.1 新增 `OpenAiCompatibleRawModelGateway`（`POST {base-url}/chat/completions`、Bearer 鉴权、文本与 `image_url` 内容块序列化、`supportsMultimodal()` 由配置开关决定、连接与读取超时非零缺省）；验证 `OpenAiCompatibleRawModelGatewayTest` 覆盖纯文本、含图、缺凭证、超时与智谱/Kimi/MiniMax 配置实例
- [x] 2.2 为通用通道补充守门包装下的输出完整性与审计用例；验证 `GuardedModelGatewayMultimodalTest` 扩展用例通过，响应经守门脱敏且审计 `provider` 为配置条目名称

## 3. 运行时注册表与持久化热更新

- [x] 3.1 新增模型配置条目模型与 `ModelConfigStore`：持久化到本地 JSON（临时文件 + 原子替换）、启动时加载、损坏时回退 profile/env 并记录错误；验证 `ModelConfigStoreTest` 覆盖读写往返、原子写入与损坏回退
- [x] 3.2 新增 `ModelRegistry`：按条目协议构造 `RawModelGateway` 并包成 `GuardedModelGateway`，发布不可变 `RoutingSnapshot`（`AtomicReference`），保存时先校验再原子替换、失败保留旧快照；验证 `ModelRegistryTest` 覆盖热更新生效、失败回滚与在途快照不变

## 4. 规则路由与有界降级

- [x] 4.1 新增 `ModelRouter` 接口与 `RuleBasedModelRouter`：含图 → 视觉角色且只选 `supportsMultimodal()` 通道、推理/工具任务 → 推理角色、其余 → 轻量角色；验证 `RuleBasedModelRouterTest` 覆盖三类命中、规则顺序与无视觉通道时的降级
- [x] 4.2 新增 `RoutingModelGateway implements ModelGateway`：每轮固定取一次 `RoutingSnapshot`，按候选序列调用已守卫通道，首选失败最多降级一次，流式首个增量发出后禁止切换；验证 `RoutingModelGatewayTest` 覆盖成功选路、超时降级、两次失败、流式不重发与审计通道记录
- [x] 4.3 调整 `ModelGatewayConfig`：按 `routing.enabled` 分流装配原单通道 `GuardedModelGateway` 或 `RoutingModelGateway`，并校验 `ChatTurnOrchestrator`、`AgentScopeModelAdapter` 无需厂商分支；验证 `ModelGatewayConfigTest`、`AgentScopeModelAdapterTest` 与 `ChatTurnOrchestratorAttachmentTest` 在开关两种配置下均通过

## 5. Admin API 与鉴权审计

- [x] 5.1 在 `echannel-agent-app` 的 `dto` 包新增模型配置请求/视图类型（列表视图凭据仅含「已配置」状态或掩码），并新增 `ModelConfigAdminController`（`/api/v1/admin/models` 列表、新增、修改、删除、启停、路由配置、连通性测试）；验证控制器测试覆盖参数校验、掩码回显与连通性成功/失败如实反馈
- [x] 5.2 扩展 `AdminSkillsAuthFilter` 拦截路径至 `/api/v1/admin/models/**` 并复用 `requireAdmin` 门禁与审计；验证管理员放行、USER 拒绝（1016）与审计不含凭证的用例通过

## 6. 模型管理界面与侧栏入口

- [x] 6.1 在 `echannel-agent-web/src/home/modules.ts` 增加 `adminOnly` 的 `models` 视图与 `?view=models` 深链（位于「运维台」之后、管理员区其他入口之前），补 `ShellSidebar.vue` 图标与权限过滤；验证管理员可见「模型管理」、普通用户不可见且深链显示无权限提示，与并行「全局技能」入口共存时顺序不冲突
- [x] 6.2 新增 `src/api/models.ts` 与 `ModelsView.vue`：协议/端点/模型标识/鉴权/超时/视觉开关/路由角色表单、启停、删除、测试连接、保存后立即生效状态与失败如实提示；验证 `npm --prefix echannel-agent-web run build` 通过，且 `StatusView.vue` 运维台仍不发任何写请求

## 7. 集成验证与部署口径

- [x] 7.1 在 `docs/docker-deployment.md` 补充模型配置持久化挂载卷、智谱与 Kimi/MiniMax 等同协议模型录入示例、`routing.enabled` 灰度与回滚步骤；验证文档命令与 `.env.docker.example`、`docker-compose.yml` 逐项对应
- [x] 7.2 执行 `mvn -pl echannel-agent-core,echannel-agent-runtime,echannel-agent-app -am test`、前端构建及 `openspec validate add-zhipu-model-routing --strict`；验证全部测试通过且规范无错误。已知豁免：`RequirementDecompositionLiveChannelTest` 依赖真实远端模型输出为约定 JSON 的用例在离线/远端波动时失败（与归档变更无关的既有 Live 测试）；全量跑批时需先 `clean` 规避增量编译脏产物

## Workflow follow-up

- 评审通过后按项目流程归档本变更，核对归档后的 `model-channel-routing`、`admin-model-config` 与 `web-console-shell` 主规格，并同步 `web-console-shell` Purpose 中的视图数量。

# Proposal

## Why

当前 `echannel-agent` 一次只能装配一个 `RawModelGateway`（`agent.model.provider` 单选），agnes 的多模态、newland 的推理/编程与智谱免费模型无法在同一运行实例内按请求协同；同时通道只在启动时由环境变量与 profile 装配，每接入一个模型（如智谱 GLM、Kimi、MiniMax）都要改配置并重启。需要请求级自动选路与可热更新的管理界面，让同协议模型通过配置即可接入。

## What Changes

- 新增通用 OpenAI 兼容通道 `OpenAiCompatibleRawModelGateway`，将智谱作为首条配置实例（默认 `glm-4.7-flash`，视觉用 `glm-4.6v-flash`）；同协议模型（智谱 GLM、DashScope、Kimi、MiniMax、DeepSeek、vLLM/LiteLLM 代理等）后续通过配置接入，**无需新增后端适配类**。既有 Anthropic Messages 与 Ollama 适配保留。
- 将通道装配从「单一 provider 互斥」扩展为「多候选通道并存 + 单一 `ModelGateway` 入口」：新增 `RoutingModelGateway`，按每轮请求选择候选通道，候选通道各自包一层 `GuardedModelGateway`，保持守门无旁路。
- 新增确定性规则路由 `ModelRouter`（默认 `RuleBasedModelRouter`）：含图片/附件 → 视觉通道；纯文本推理/编程/工具调用 → 推理通道；轻量问答与失败降级 → 智谱免费 Flash。规则优先级与降级目标可配置。
- 路由失败时按配置的降级链有界重试一次，并在响应与审计中记录实际命中的通道；不改变面向用户的文案规范与 `DEGRADED` 状态语义。
- 新增运行时模型注册表与配置热更新：管理员经 `/api/v1/admin/models` 增删改查、启停、连通性测试与路由角色绑定，保存后原子替换路由表立即生效，在途请求不受影响；凭证只写不回显，配置持久化并在启动时恢复。
- 在管理界面新增仅管理员可见的「模型管理」视图（`?view=models`），与只读「运维台」隔离；保留 `agent.model.provider` 单选模式作为兼容与紧急回滚路径。本次**不引入**用于意图识别的上层 LLM 分类模型。

## Capabilities

### New Capabilities
- `model-channel-routing`: 多模型通道并存下的请求级路由决策、模态/能力匹配、故障降级、审计与配置契约。
- `admin-model-config`: 管理端模型接入配置、凭据保护、连通性测试、持久化与热更新生效契约。

### Modified Capabilities
- `web-console-shell`: 侧栏新增管理员可见的「模型管理」入口（位于「运维台」之后、管理员区其他入口之前）与 `?view=models` 深链；与并行交付的「全局技能」入口共存时保留双方导航。

## Impact

- 代码：`echannel-agent-core` 的 `model` 包（通用 OpenAI 兼容通道、`RoutingModelGateway`、`ModelRouter`、运行时注册表与装配配置）；`echannel-agent-runtime` 的 `AgentProperties`；`echannel-agent-app` 的管理端控制器、服务、DTO、鉴权过滤器与审计；`echannel-agent-web` 的导航注册表、模型 API 与「模型管理」视图。
- 配置与部署：`application.yml`、`application-zhipu.yml`、`.env.docker.example`（新增 `ZHIPU_API_KEY` 等）、`docker-compose.yml` 增加模型配置持久化挂载卷；现有 `application-newland.yml` / `application-agnes.yml` 保持可用；不新增数据库依赖。
- 外部系统：智谱开放平台 `https://open.bigmodel.cn/api/paas/v4`（免费目录模型），以及后续经同一 OpenAI 兼容适配器接入的 Kimi、MiniMax 等；运维台只读协议不变。

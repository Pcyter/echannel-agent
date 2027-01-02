# Proposal

## Why

启用 RDMP 登录鉴权后，浏览器页面可以正常查询需求，但 Agent 对话中的需求查询、创建、审批与工作流调用被 RDMP 以 `1013 请先登录` 拒绝，最终被对话层含糊地表述为“暂时查不到需求/需求平台未登录或登录态已失效”。

根因是服务间身份链未闭合：Runtime/Graph 直连 RDMP 时只依赖可选的 `X-Internal-Token`，而当前本地与 Docker 环境均未配置该凭证，compose 又默认将其留空（即关闭内部通道）；同时配置缺失或不一致时没有启动校验，`1013` 也未与“需求不存在”“平台不可达”区分，导致部署问题被误判为登录态或数据问题。

## What Changes

- 明确并补齐 Agent → RDMP 的服务间认证配置：RDMP、Runtime、Graph 三处使用一致的内部凭证；本地开发与 Docker 演示提供可用的默认配置，生产仍要求显式设置并在缺失时给出明确告警/失败策略。
- 增加启动期配置校验与运行期诊断：内部通道关闭、Runtime/Graph 未配置凭证或三处不一致时，日志直接指出受影响调用与修复项；不得输出凭证明文。
- 保留并验证终端操作人透传：内部认证通过后，写操作继续记录当前对话用户，只读查询使用受控的服务身份；浏览器 `X-User-Id` 仍不能覆盖 Bearer Token 身份。
- 区分 RDMP `1013/1015/1016` 与“查不到需求”“平台暂时不可用”：对话给出“Agent 服务未获需求平台授权/需改密/无权限”的可执行提示、追踪号与部署侧修复指引，不泄露内部 Token。
- 补充覆盖未配置、凭证不一致、凭证有效、Bearer 优先、操作人透传及对话文案的自动化测试与部署文档/自检命令。

本变更不把浏览器用户 Token 透传进 Agent 异步对话，不改变用户登录、会话有效期与 RBAC 规则。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `rdmp-user-authentication`: 补充内部服务凭证的部署一致性、启动诊断、认证失败语义及操作人透传验收要求。
- `rdmp-dialogue-tool-calling`: 补充工具调用遇到 `1013/1015/1016` 时的用户可见提示、错误分类与不得误报“需求不存在”的要求。
- `graph-requirement-workflow`: 补充 Graph 工作流调用 RDMP 时内部凭证配置、失败可诊断性与操作人保留要求。

## Impact

- **RDMP**：`AuthFilter`、`AuthProperties` 及启动配置校验/诊断；认证响应与安全审计口径不变。
- **Runtime**：`RdmpClient`、`RdmpProperties`、错误分类与 `UserFacingText`；查询/创建/审批/驳回及实体解析路径均受益。
- **Graph**：`RequirementWorkflowToolsProperties`、`RdmpRequirementWorkflowTools` 的配置校验和错误信息。
- **部署与配置**：`.env.docker.example`、本地环境样例、`docker-compose.yml`、`README.md`、`docs/docker-deployment.md`、本地启动/冒烟脚本。
- **测试**：`AuthFilterTest`、`RdmpClientTest`、`UserFacingTextTest`、`RdmpRequirementWorkflowToolsTest` 及必要的配置绑定/集成测试。
- **兼容性**：不新增外部 API，不修改数据库结构；已正确配置内部凭证的环境行为不变，未配置环境的启动日志与对话错误提示会变化。

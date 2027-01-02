# Design

## Context

- RDMP 已按 `add-rdmp-user-auth` 落地双身份：浏览器 Bearer 会话优先；无 Bearer 时校验 `X-Internal-Token`，通过后接受 `X-User-Id` 作为操作人；两者均无则返回 HTTP 401、`code=1013`。
- Runtime 的 `RdmpClient` 与 Graph 的 `RdmpRequirementWorkflowTools` 直连 RDMP，并分别从 `RDMP_INTERNAL_TOKEN`、`WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN` 读取凭证；配置默认空字符串，空值时不发送 `X-Internal-Token`。
- 当前 `.env.docker`、`.env.local` 均未设置内部凭证，`docker-compose.yml` 也以 `${...:-}` 注入空值。因此浏览器经网关访问 RDMP 正常，但 Agent 工具链的查询、创建、审批、驳回和 Graph 落库会收到 `1013`。
- 对话入口 `ChatStreamController`/`ChatTurnOrchestrator` 从 `TraceContext.userId()` 取操作人；`TraceIdFilter` 信任入站 `X-User-Id`，而前端 `api/client.ts` 固定发送 `X-User-Id: web-console`，未使用登录会话中的 `username`。这使服务认证修复后仍存在操作人不准确的问题。
- `UserFacingText` 目前只识别 `1001/1005–1010`；`1013` 会落入通用 `RDMP/需求平台` 分支，被表述为“需求平台暂时不可用”。模型或编排层若再结合空结果生成自然语言，容易出现“暂时查不到需求/未登录或登录态已失效”的误报。

## Goals / Non-Goals

**Goals:**

- 让 Agent 服务端到 RDMP 的服务认证在本地、Docker 与部署环境中可配置、可自检、可诊断。
- 在不向 Agent 异步链路透传浏览器 Bearer Token 的前提下，保留终端用户操作人。
- 把 RDMP `1013/1015/1016` 与“需求不存在”“上游不可达”明确分类，避免误导用户重新登录或核对不存在的编码。
- 保持现有统一响应信封、错误码、审计口径、网关路由和数据库结构不变。

**Non-Goals:**

- 不把浏览器 Token 注入 SSE/AG-UI/A2A 异步轮次，不做 Token 刷新、委托授权或 OAuth2 token exchange。
- 不实现服务间 mTLS、JWT、细粒度服务账号角色或凭证热轮换。
- 不改变 RDMP 用户登录、8 小时会话、强制改密、RBAC 与审计规则。
- 不重构 Graph/Runtime 的工具目录、审批编排或幂等机制。

## Decisions

### D1. 认证模型保持“内部共享凭证 + 终端用户透传”，不改为浏览器 Token 透传

Runtime/Graph 继续使用 `X-Internal-Token` 证明“调用来自受信服务”，RDMP 据此接受 `X-User-Id`。浏览器 Bearer Token 只用于用户直连 RDMP 的 HTTP 请求，不进入对话后台工具调用。

理由：对话轮次包含 SSE、排队、插话、审批恢复、Graph checkpoint 恢复和 A2A 任务，生命周期可能超过浏览器 Token 或跨重连；透传用户 Token 会把网页会话过期、改密、登出与进行中的 Agent 任务强耦合，并要求每一跳异步上下文保存和刷新用户凭证。

备选：

- **全链路透传用户 Bearer Token**：身份最贴近登录用户，但需改造 ChatRequest/SSE、任务存储、审批续跑、Graph 恢复和 A2A，且 Token 过期会中断任务；本期不做。
- **完全使用单一服务账号**：实现最简单，但会丢失提出人/审批人审计，无法满足操作人透传要求。

### D2. 凭证配置分环境给默认值，但生产显式覆盖

- Docker Compose 为 `RDMP_INTERNAL_TOKEN` 与 `WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN` 提供同一个仅用于本地演示的非空默认值（通过 `${RDMP_INTERNAL_TOKEN:-dev-internal-token}` 一类机制），并在 `.env.docker.example` 与 `.env.local` 样例中说明“生产必须覆盖”。
- 部署文档保留“三处必须一致”：RDMP 校验值、Runtime 值、Graph 值。生产 `.env.docker` 不提交真实密钥；若用户已显式设置空值，不悄悄覆盖为弱默认值，而由启动自检和部署检查报错/告警。
- 本地裸跑 `scripts/run-local.sh` 从 `.env.local` 加载；补充示例键与非敏感开发默认说明。为避免把密钥写进 `application.yml`，默认值优先放在 compose/env 示例；如本地无 env 启动需要开箱即用，可在 `application-local.yml` 中放明确标注 `dev-only` 的默认值，主 `application.yml` 仍默认为空。
- `echannel-agent-app` 与 `echannel-agent-runtime` 各自持有同名 `application.yml`，Boot 只加载 classpath 中优先命中的 app 版本，会遮蔽 runtime 的 `agent.rdmp.internal-token`。因此 app 的 `agent.rdmp` 必须同步配置 `internal-token` 默认值/占位符，并由启动上下文测试断言该属性非空，避免单独运行 `AgentApplication` 时误报“内部服务凭证未配置”。

理由：当前问题的直接触发条件是“默认空且无提示”。仅补文档不能防止复发；仅给生产强必填又会提高本地演示门槛。

### D3. 增加轻量启动自检，而不是引入配置中心或新依赖

在 RDMP、Runtime、Graph 各增加一个 `ApplicationRunner`/`@PostConstruct` 配置诊断组件（或在现有配置类上增加校验日志）：

- 凭证为空：WARN，列出受影响链路与对应环境变量名，不阻止启动。
- 凭证长度不足（如少于 16 字符）或仍使用已知开发默认值：在非 `local/dev` profile 下输出 WARN；生产 profile 可按配置开关升级为 fail-fast（默认先 WARN，避免现网滚动发布被意外阻断）。
- RDMP 侧无法知道 Runtime/Graph 的值，因此“三方一致性”通过部署清单、compose 同一变量、冒烟脚本和可选的“启动后认证探针”保证：Runtime/Graph 启动后可调用一个最轻量 RDMP 只读端点或专门的内部凭证自检端点，记录成功/失败；不输出凭证。

备选：新增集中配置一致性校验服务（过度设计）；仅靠 actuator/env（会暴露配置且不一定启用）。

### D4. 扩展 RDMP 错误分类：认证授权错误优先于通用 RDMP 不可用

在 Runtime 的错误转换与 `UserFacingText` 中增加明确分支：

- `1013` → “Agent 服务尚未获得需求平台访问授权（服务凭证缺失或不一致，或登录会话失效）”，下一步为联系管理员检查内部凭证/重新登录控制台；带 traceId。
- `1015` → “需求平台身份仍需修改初始密码，本次未执行写入”。
- `1016` → “当前身份无权执行该需求操作，本次未执行写入”。
- 连接异常仍由 `RdmpUnavailableException` 走“需求平台暂时不可用/可重试”，不得与 `1013` 合并。

`RdmpClient.call` 已能解析响应体业务码；实现时保留 `RDMP code=1013 ...` 作为内部 reason，在 `UserFacingText.classify` 中先匹配具体码，再落入通用 `RDMP/需求平台` 分支。工具异常进入证据链的信息不变，但最终用户文案不得包含 `X-Internal-Token`。

Graph 侧同样识别上游 `1013/1015/1016`，将工作流置于可读失败态，提示修复配置后从 checkpoint/落库阶段恢复，而不是从头重跑或声称“需求不存在”。

### D5. 对话操作人从登录会话派生，服务间继续透传 `X-User-Id`

- 前端 `api/client.ts` 的对话请求不再固定 `userId: 'web-console'`，改为从 `auth/session.ts` 的 `getUser()?.username` 派生；未登录或匿名通道省略该头或使用受控 `anonymous`。
- 后端 `TraceIdFilter`/`ChatTurnOrchestrator` 已把 `X-User-Id` 放入 `TraceContext` 并作为 `turn.userId()`；写工具通过 `ToolContext.userId()` 传到 `RdmpClient` 的 `X-User-Id`。本变更补齐前端来源和测试，不改变后端透传协议。
- Runtime 只读查询当前使用固定 `agent-reader`。保留该服务身份用于查询即可；若要让审计区分“谁触发的查询”，可在查询请求也透传终端用户 `X-User-Id`，RDMP 内部认证仍只认 `X-Internal-Token`。为控制范围，查询审计增强可作为可选项，写操作人准确性是验收重点。
- 安全边界不变：浏览器直连 RDMP 时 Bearer 优先，伪造 `X-User-Id` 被忽略；服务凭证通道仅接受来自 Runtime/Graph 的网络调用，不向浏览器开放该头的认证效力（网关不额外剥离也可，因浏览器不知道凭证；文档提示不要把内部凭证写入前端）。

### D6. 部署自检与冒烟

扩展 `scripts/smoke-rdmp.sh` 或新增轻量 `scripts/check-rdmp-service-auth.*`：

1. 不携带凭证访问受保护端点，断言 `1013`。
2. 使用配置的内部凭证 + `X-User-Id=smoke-agent` 调用只读端点，断言 `code=0`。
3. 可选：调用一个不产生业务写入的认证自检端点（若新增）验证三方配置一致。
4. 检查 compose 渲染：`docker compose config` 中三个服务的凭证变量非空且引用同一变量（只比较是否存在/哈希，不打印明文）。

## Risks / Trade-offs

- [共享静态凭证泄露] → 仅在内网服务间使用，不进入前端、日志和对话；提供生产覆盖与长度告警，后续可升级 mTLS/短期凭证。
- [开发默认凭证被带到生产] → 已知默认值在非 dev profile 下告警，部署文档与 `.env.docker.example` 明确必须覆盖；不把真实密钥提交仓库。
- [空凭证时启动自检只告警不阻断，现网仍可能运行在错误配置上] → 告警 + 冒烟脚本 + 对话明确诊断三层发现；可通过配置开关在生产升级为 fail-fast。
- [前端从登录用户派生 `X-User-Id` 后，旧的未登录对话入口可能变成 `anonymous`] → 这是受控默认值；RDMP 写操作需内部凭证，且现有控制台本身有登录门禁。若存在独立匿名演示入口，保留显式演示账号配置而非伪造真实用户。
- [认证失败被模型改写为“查不到需求”] → 在工具错误文本和系统提示/降级映射中固定分类，增加 `UserFacingText` 与端到端测试；错误 evidence 保留 code/traceId。
- [Graph checkpoint 在凭证修复后的恢复语义] → 失败发生在落库前/落库调用返回 401 时不产生业务写入，快照保留；恢复时复用同一幂等键，避免重复创建。

## Migration Plan

1. 合入代码与测试；更新 `.env.docker.example`、`.env.local` 样例、compose 默认值（仅开发演示）和部署文档。
2. 现有环境在 `.env.docker`/`.env.local` 中设置同一个非空 `RDMP_INTERNAL_TOKEN`，并令 `WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN` 取相同值；或依赖开发默认值重启 RDMP、Runtime、Graph。
3. 依次重启 rdmp、runtime、graph；查看启动日志无“凭证缺失/不一致”告警。
4. 运行冒烟/自检：内部凭证只读调用成功；网页登录后在对话中查询需求成功；授权创建一条测试需求并核对 reporter 为当前登录用户。
5. 回滚：还原代码与环境变量并重启即可；无数据库结构或数据迁移。若回滚到旧代码，新设置的内部凭证仍兼容旧版“有值即发送/校验”的逻辑。

## Open Questions

- 是否需要新增专用的 `/api/v1/auth/internal-check` 只读端点用于启动后探针？可在实现时决定；复用现有需求分页接口已能完成验证，但会产生一次业务查询日志。
- 生产环境的“弱凭证/默认凭证 fail-fast 开关”命名与默认值可在实现阶段按现有配置风格确定，不影响规格中的告警与诊断要求。

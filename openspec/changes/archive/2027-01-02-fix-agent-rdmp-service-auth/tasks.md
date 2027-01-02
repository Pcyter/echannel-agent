# Tasks

## 1. 配置基线与启动自检

- [x] 1.1 核对并调整 `docker-compose.yml`：为 RDMP 与 Runtime 的 `RDMP_INTERNAL_TOKEN`、Graph 的 `WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN` 提供同一套仅用于本地演示的非空默认值，保留显式环境变量覆盖；通过 `docker compose config` 与变量存在性检查，确认三项引用一致且不打印明文。
- [x] 1.2 更新 `.env.docker.example` 的内部凭证说明：明确三项必须一致、生产必须替换开发默认值、不得把真实凭证提交仓库；检查示例可被 compose 正常解析。
- [x] 1.3 在 RDMP 增加内部凭证启动自检：空值时 WARN 说明内部通道关闭及 `1013` 影响，非空时只记录“已配置”；新增/更新配置测试覆盖空值、已配置和日志不含凭证值。
- [x] 1.4 在 Runtime 与 Graph 分别增加对应启动自检：空值时 WARN 指出受影响的需求工具/工作流及环境变量名，服务仍可启动；为两处配置组件补充单测或启动上下文测试，验证空值与非空分支且不泄露凭证。
- [x] 1.5 如实现生产弱凭证 fail-fast 开关，在 `application.yml` 与部署文档中补齐配置项；若决定本期仅告警，则删除该开关相关代码，保持默认行为可预测，并用测试锁定“空值不阻止启动”。
- [x] 1.6 修复 `AgentApplication` 自有 `application.yml` 遮蔽 runtime 配置导致 `agent.rdmp.internal-token` 缺失的问题：在 app 配置补齐同一默认值/占位符，并在 `AgentApplicationTests` 断言 `RdmpProperties.internalToken` 非空；运行上下文测试确认启动日志为“内部服务凭证已配置”。

## 2. RDMP 认证日志与身份边界回归

- [x] 2.1 在 `AuthFilter` 的认证失败分支补充可区分原因的安全日志：无凭证、Bearer 无效/过期、内部凭证缺失或不匹配；包含 path、traceId，不记录 Token、Authorization 或 `X-Internal-Token` 原文。扩展 `AuthFilterTest` 覆盖三类失败及日志脱敏。
- [x] 2.2 保持 Bearer 优先与 `X-User-Id` 不可伪造：补充/回归测试“有效 Bearer + 伪造 X-User-Id”“有效内部凭证 + X-User-Id=alice”“无有效凭证 + X-User-Id”三种情况，确认操作人分别为 Bearer 用户、alice、拒绝访问。
- [x] 2.3 验证强制改密与权限错误仍由 `AuthInterceptor` 返回 `1015/1016`，且内部服务身份不会被浏览器改密规则意外放大；运行 `mvn -pl echannel-agent-rdmp -am test` 中认证相关测试并记录结果。

## 3. Runtime 错误语义与操作人透传

- [x] 3.1 调整 `RdmpClient` 的错误转换：保留上游业务码与 traceId，确保 `1013/1015/1016` 不被转成连接不可达或“数据不存在”；在 `RdmpClientTest` 增加三个错误码及非 JSON 401 响应的契约测试。
- [x] 3.2 在 `UserFacingText` 增加 `1013/1015/1016` 的独立分类与中文提示，`1013` 明确指向“Agent 服务凭证缺失/不一致或会话失效”及管理员修复路径，并保留 traceId；更新 `UserFacingTextTest`，断言不出现“需求不存在/暂时查不到需求/平台暂时不可用”的误报，且不包含凭证。
- [x] 3.3 检查需求实体解析、幂等查重和查询空结果分支，确保认证异常向上传播而不是被捕获成 0 条或“编码不存在”；为编码查询/审批预检补一个 `1013` 传播测试，确认不缓存空结果、不执行后续写入。
- [x] 3.4 将网页对话的 `X-User-Id` 从固定 `web-console` 改为从当前登录会话 `getUser()?.username` 派生，覆盖普通对话、流式对话、插话/重试等复用 `api/client.ts` 的请求；前端测试或构建验证未登录时不伪造真实用户。
- [x] 3.5 验证 Runtime 写工具经 `ToolContext.userId()` → `RdmpClient` → RDMP 的操作人链路；补充 `RequirementCreateTool`/审批工具测试，断言有效内部凭证下 `X-User-Id` 为当前用户，缺失时错误按 `1013` 分类。
- [x] 3.6 运行 `mvn -pl echannel-agent-runtime -am test` 与前端对应单测/类型检查，修复本变更引入的失败。

## 4. Graph 工作流认证与恢复

- [x] 4.1 核对 `RdmpRequirementWorkflowTools` 在所有 RDMP 请求上发送内部凭证，并统一 HTTP 401/403 错误体解析，使 `1013/1015/1016` 保留业务码与 traceId；扩展 `RdmpRequirementWorkflowToolsTest` 覆盖凭证发送和三个错误码。
- [x] 4.2 在工作流失败态映射中区分“访问授权未就绪”和“平台不可达/数据不存在”，提示联系管理员核对凭证且本次无写入；增加落库节点 `1013` 的流程测试，断言快照保留、无需求/审批记录、恢复时复用原幂等键。
- [x] 4.3 运行 `mvn -pl echannel-agent-graph -am test`，确认既有审批意见、状态流转和 checkpoint 测试无回归。

## 5. 部署文档与自检命令

- [x] 5.1 更新 `README.md` 与 `docs/docker-deployment.md`：给出 RDMP、Runtime、Graph 三处配置示例、重启顺序、启动告警含义、`1013/1015/1016` 的排查步骤，以及“网页重新登录不能修复服务间凭证不一致”的说明；按文档逐条核对命令可执行。
- [x] 5.2 扩展 `scripts/smoke-rdmp.sh`（必要时补充 Windows 等价脚本）：验证无凭证返回 `1013`、有效内部凭证只读查询成功、错误凭证被拒绝；脚本不得回显 Token，使用环境变量读取并支持 `RDMP_BASE_URL` 覆盖。
- [x] 5.3 如新增内部认证探针端点，补齐其匿名/内部凭证访问策略、统一响应信封、最小权限测试和文档；若复用需求分页完成自检，则在脚本中明确该查询不产生写入，避免新增无必要 API。

## 6. 端到端验证

- [ ] 6.1 使用开发默认凭证启动或重启 RDMP、Runtime、Graph，检查三处启动日志无凭证缺失告警；运行内部凭证冒烟并保存关键结果（不保存凭证值）。
- [ ] 6.2 网页登录后在对话中查询存在与不存在的需求：存在时返回真实数据；不存在时才提示编码/条件无命中；临时清空 Runtime 凭证并重启后，对话必须提示服务授权未就绪而非“查不到需求”，验证后恢复配置。
- [ ] 6.3 以当前登录用户授权创建一条测试需求并执行审批/驳回路径之一，核对 RDMP 记录中的提出人/操作人为该用户、审计 traceId 可串联；验证 Graph 既有需求评审在凭证有效时可完成预检与落库。
- [x] 6.4 运行受影响模块的完整测试与 `openspec validate fix-agent-rdmp-service-auth --strict`，记录任何既有失败或未执行的浏览器/部署验证；确认无凭证、Token 或密码进入日志与最终回复。

## Workflow follow-up

- 评审通过并完成端到端验证后，按项目流程归档该变更并同步主规格。

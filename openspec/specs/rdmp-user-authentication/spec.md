# rdmp-user-authentication Specification

## Purpose

为 RDMP 控制台和受信内部调用提供可验证的登录身份、可撤销会话与密码安全边界，确保需求操作人不再由调用方随意声明。

## Requirements

### Requirement: 账号密码登录

系统 SHALL 提供 `POST /api/v1/auth/login`，接收登录名与密码；校验成功后返回不透明访问 Token、过期时间和当前用户摘要。登录失败 MUST 返回统一响应信封，且不得区分“账号不存在”和“密码错误”。

#### Scenario: 管理员登录成功

- **WHEN** 使用启用状态的正确登录名和密码调用登录接口
- **THEN** 返回 `code=0`、非空 Token、过期时间及用户的 `id`、`username`、`displayName`、`role`、`mustChangePassword`

#### Scenario: 凭证错误

- **WHEN** 使用不存在的登录名或错误密码调用登录接口
- **THEN** 返回 HTTP 401、`code=1011` 和“登录名或密码错误”，不签发 Token

#### Scenario: 停用用户登录

- **WHEN** 已停用用户使用正确密码登录
- **THEN** 返回 HTTP 401、`code=1012` 和“账号已停用”，不签发 Token

#### Scenario: 登录参数缺失

- **WHEN** 登录名或密码为空白
- **THEN** 返回 HTTP 400、`code=1006`，且不查询或校验会话

### Requirement: 访问令牌校验

系统 SHALL 校验 `Authorization: Bearer <token>`，仅接受存在、未过期且未撤销的会话，并将对应用户作为请求身份。Token 原文 MUST NOT 写入数据库、响应日志或业务审计内容。

#### Scenario: 有效令牌访问当前用户

- **WHEN** 携带有效 Token 调用 `GET /api/v1/auth/me`
- **THEN** 返回当前用户摘要，不返回密码哈希或 Token 摘要

#### Scenario: 未携带令牌访问受保护接口

- **WHEN** 未携带 Token 调用需求列表、字典、统计或用户管理接口，且未提供受信内部服务凭证
- **THEN** 返回 HTTP 401、`code=1013` 和“请先登录”，不执行对应业务查询或写入

#### Scenario: 伪造或过期令牌

- **WHEN** Token 不存在、格式错误、已过期或已撤销
- **THEN** 返回 HTTP 401、`code=1013`，不建立认证上下文，不继续调用业务接口

#### Scenario: 认证错误保持统一响应结构

- **WHEN** 任一受保护请求认证失败
- **THEN** 响应体包含 `code`、`message`、`data=null` 与 `traceId`，不返回 HTML 登录页或堆栈信息

### Requirement: 登录接口与健康检查匿名可用

系统 MUST 允许匿名访问登录接口、健康检查及现有静态/错误分派所需最小路径；除明确白名单外，不得因 HTTP 方法或 `/api/v1` 子路径不同而绕过认证。MCP 端点 SHALL 使用独立凭证策略，不得因浏览器会话规则意外开放。

#### Scenario: 匿名登录与健康检查

- **WHEN** 未认证调用登录接口或 `/actuator/health`
- **THEN** 请求不被登录拦截器拒绝；登录结果由凭证校验决定，健康检查保持原有响应

#### Scenario: 未列明白名单的接口

- **WHEN** 未认证调用 `/api/v1/users`、`/api/v1/dicts` 或其他未明确放行的 `/api/**` 路径
- **THEN** 返回 HTTP 401 和 `code=1013`，而不是落到匿名业务身份

### Requirement: 退出登录撤销当前会话

系统 SHALL 提供 `POST /api/v1/auth/logout`，认证后撤销当前 Token 对应会话；退出成功返回 `code=0`。重复退出同一 Token SHALL 按幂等成功处理，但后续携带该 Token 访问受保护接口必须被拒绝。

#### Scenario: 退出后令牌失效

- **WHEN** 用户登录后调用退出，再使用原 Token 查询当前用户
- **THEN** 退出返回成功，后续查询返回 HTTP 401、`code=1013`

#### Scenario: 重复退出

- **WHEN** 使用已经撤销但尚未过期的 Token 再次调用退出
- **THEN** 接口返回 `code=0`，不产生新的有效会话

### Requirement: 修改本人密码

系统 SHALL 允许已登录用户通过 `POST /api/v1/auth/change-password` 提交原密码和新密码；原密码校验通过且新密码符合策略后更新密码哈希。除当前会话外的其他会话 MUST 被撤销，当前会话可保留或按实现重新签发，但响应必须让前端重新获取用户状态。

#### Scenario: 原密码正确且新密码合法

- **WHEN** 用户提交正确原密码和不少于 8 位、同时包含字母与数字的新密码
- **THEN** 密码更新成功，`mustChangePassword=false`，其他已有 Token 失效

#### Scenario: 原密码错误

- **WHEN** 提交的原密码与当前密码哈希不匹配
- **THEN** 返回 HTTP 400、`code=1014`，密码、`mustChangePassword` 与会话均不变

#### Scenario: 新密码不符合策略

- **WHEN** 新密码少于 8 位、不同时包含字母和数字，或与原密码相同
- **THEN** 返回 HTTP 400、`code=1006`，不更新密码

### Requirement: 首次登录强制修改初始密码

使用内置初始密码 `123456`（`admin` 可由部署配置覆盖）或管理员重置后的临时密码登录时，用户摘要 SHALL 标记 `mustChangePassword=true`。此类会话只允许查询本人信息、修改密码和退出；访问其他业务接口 MUST 返回 HTTP 403、`code=1015`，直至密码修改完成。

#### Scenario: 内置普通用户首次访问需求

- **GIVEN** `user01` 使用初始密码 `123456` 登录且尚未修改密码
- **WHEN** 使用该 Token 查询需求列表
- **THEN** 返回 HTTP 403、`code=1015` 和“请先修改初始密码”，不返回需求数据

#### Scenario: 修改密码后恢复访问

- **WHEN** 该管理员完成合法密码修改后再次查询需求列表
- **THEN** 请求通过强制改密检查并按其角色正常返回

### Requirement: 会话有效期与服务端撤销

登录会话 SHALL 具有可配置有效期，默认 8 小时；过期会话不得自动续期。账号停用、密码重置或修改密码后，除明确保留的当前改密会话外，该用户所有有效会话 MUST 立即失效。

#### Scenario: 会话到期

- **WHEN** Token 的过期时间已到
- **THEN** 即使 Token 摘要存在且未被主动撤销，访问也返回 HTTP 401、`code=1013`

#### Scenario: 管理员重置密码后旧会话失效

- **WHEN** 管理员重置某用户密码，该用户随后使用重置前签发的 Token 访问
- **THEN** 返回 HTTP 401、`code=1013`；使用新临时密码可以登录且被要求改密

### Requirement: 受信内部服务身份兼容

系统 SHALL 支持独立的内部服务凭证，供 Graph、Runtime 等服务直接调用 RDMP。凭证有效时，系统接受其传递的终端用户标识并建立受信内部上下文；该通道 MUST NOT 开放给浏览器 Token，也不得允许普通用户通过 `X-User-Id` 覆盖 Token 身份。对话写操作的提出人、审批人或评论人 SHALL 沿用调用链中的终端用户标识；只读查询可使用受控服务身份，且不得把查询行为记成终端用户的写操作。

#### Scenario: 内部服务保留终端操作人

- **GIVEN** 请求携带有效内部服务凭证和 `X-User-Id=alice`
- **WHEN** 内部服务创建需求或添加评论
- **THEN** 操作人记录为 `alice`，且不要求 `alice` 拥有 RDMP 浏览器会话

#### Scenario: 网页对话使用当前登录用户作为操作人

- **GIVEN** 用户 `alice` 已登录控制台并通过网页对话授权创建需求
- **WHEN** Runtime 经内部凭证调用 RDMP 且调用链携带 `alice`
- **THEN** 新需求的提出人记录为 `alice`，而不是固定的 `web-console`、`agent-reader` 或 `anonymous`

#### Scenario: 普通用户伪造请求头

- **GIVEN** `bob` 已登录但不是管理员，请求同时携带其 Token 和 `X-User-Id=alice`
- **WHEN** 创建需求或评论
- **THEN** 操作人记录为 `bob`，忽略伪造的 `X-User-Id`

#### Scenario: 内部凭证缺失

- **WHEN** 请求只携带任意 `X-User-Id`，既无用户 Token 也无有效内部服务凭证
- **THEN** 返回 HTTP 401、`code=1013`，不得按该请求头执行业务写入

### Requirement: 认证审计不泄露秘密

系统 SHALL 记录登录成功、登录失败、退出、改密和管理员重置密码的安全审计日志，包含登录名或用户 ID、来源追踪标识、结果与时间；MUST NOT 记录明文密码、完整 Token、Authorization 请求头或密码哈希。

#### Scenario: 登录失败日志

- **WHEN** 一次登录因密码错误失败
- **THEN** 服务日志包含登录名、失败原因和 `traceId`，不包含请求密码或 Authorization 内容

### Requirement: 内部服务凭证配置可启动自检

RDMP、Runtime 与 Graph SHALL 在启动时检查各自用于服务间调用的内部凭证配置。RDMP 或 Runtime 的 `RDMP_INTERNAL_TOKEN` 为空、Graph 的 `WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN` 为空时，服务 MUST 输出明确的 WARN 日志，说明对应内部调用将被拒绝或无法通过认证，并指出需要核对的配置项；不得静默按“内部通道关闭”运行。启动自检 MUST NOT 输出凭证原文、摘要或 Authorization 内容，也不得仅因凭证为空阻止不依赖 RDMP 的服务启动。

#### Scenario: RDMP 未配置内部凭证

- **WHEN** RDMP 启动且 `RDMP_INTERNAL_TOKEN` 为空
- **THEN** 启动日志明确提示内部服务通道已关闭、Agent/Graph 调用业务接口将返回 `1013`，并给出配置项名称；日志不包含任何凭证值

#### Scenario: Runtime 未配置内部凭证

- **WHEN** Runtime 启动且 `RDMP_INTERNAL_TOKEN` 为空
- **THEN** 启动日志明确提示对话中的需求查询与写入可能因未认证失败，并指出需与 RDMP 使用相同配置；服务仍可启动

#### Scenario: Graph 未配置内部凭证

- **WHEN** Graph 启动且 `WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN` 为空
- **THEN** 启动日志明确提示需求工作流访问 RDMP 时将缺少服务凭证，并给出对应配置项名称

#### Scenario: 凭证已配置

- **WHEN** 服务间凭证为非空且长度满足部署建议
- **THEN** 启动日志只记录“内部凭证已配置”及配置项名称，不记录凭证值；不输出缺失告警

### Requirement: 内部认证失败可定位且不泄露凭证

RDMP 对携带内部凭证但校验失败的请求 SHALL 继续返回统一的 HTTP 401、`code=1013` 响应，并在服务日志中记录请求路径、追踪标识及“内部凭证不匹配或未启用”的失败原因。日志与对话错误 MUST NOT 包含完整 Token、Authorization 或 `X-Internal-Token` 值。

#### Scenario: Runtime 与 RDMP 凭证不一致

- **WHEN** Runtime 携带非空但与 RDMP 不一致的 `X-Internal-Token` 查询需求
- **THEN** RDMP 返回 `1013`，日志可区分内部凭证校验失败与浏览器 Bearer 会话失效，且不记录凭证原文

#### Scenario: 未携带任何凭证

- **WHEN** 请求既无有效 Bearer Token 也无内部凭证访问受保护需求接口
- **THEN** RDMP 返回 HTTP 401、`code=1013` 和统一响应信封，不执行查询或写入

## ADDED Requirements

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

## MODIFIED Requirements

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

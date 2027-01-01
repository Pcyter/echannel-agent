# Design

## Context

- RDMP（`echannel-agent-rdmp`，:8084）当前无账号体系：`TraceIdFilter` 直接信任 `X-User-Id`，服务层 `Services.operator()` 取该值作为提出人、评论作者、历史操作人；前端 `rdmp/store.ts` 从 `localStorage` 读用户名、`RequirementsView.vue` 提供手工切换入口。
- 前端所有 RDMP 请求经网关 `/api/rdmp/**`（`StripPrefix=2`），`http.ts` 注入 `X-User-Id`；Graph（`RdmpRequirementWorkflowTools`，JDK `HttpClient`）与 Runtime（`RdmpClient`，`RestClient`）直连 :8084 并透传 `X-User-Id`。MCP 工具面（`McpToolCallContext`）同样以 `X-User-Id` 为调用方身份。
- `GlobalExceptionHandler` 把 `BizException` 映射为 400/404（1001→404），其余为 1006/500；统一信封为 `{code,message,data,traceId}`，业务码现行范围 1001–1010。
- 数据层为 MySQL 8 + MyBatis-Flex，DDL 以纯 SQL 脚本落在 `scripts/mysql/`（01→04，幂等），compose 首次初始化按序挂载。
- 依赖基线：Spring Boot 4.2.1（Jackson 3 线）、JDK 21、Lombok；前端 Vue 3 + Element Plus，无路由库，视图切换靠 `?view=` 与 `App.vue` 条件渲染。
- 进行中变更 `web-console-redesign` 正在重写 `App.vue` 外壳与导航（侧栏 6 视图、`?view=` 深链扩展）。本变更必须在其之后实施或合并，登录门禁包在外壳之外，用户管理作为新侧栏项。

## Goals / Non-Goals

**Goals:**

- 在 `echannel-agent-rdmp` 内闭环实现登录、服务端会话、用户与角色管理，前端提供登录页与用户管理页。
- 浏览器请求以服务端会话为准，`X-User-Id` 不再能被终端用户伪造；内部服务通过独立凭证继续代终端用户调用。
- 停用、重置密码、改密后能立即吊销会话；密码与 Token 均不以明文落库或落日志。
- 与现有统一响应信封、错误码体系、日志口径、幂等 SQL 迁移方式保持一致。

**Non-Goals:**

- 不引入完整 Spring Security 过滤器链、JWT、OAuth2、LDAP/SSO、验证码、多因素认证。
- 不做注册、找回密码、组织/部门、菜单级细粒度权限、登录限流（仅记录失败审计，可在后续变更补）。
- 不改造 Graph、Runtime、Agent 自身的认证；只给它们到 RDMP 的出站调用加服务凭证。
- 不改动网关路由与路径重写。

## Decisions

### D1. 认证实现：Servlet 过滤器 + HandlerInterceptor，不引入 Spring Security

- **选择**：新增 `AuthFilter`（`OncePerRequestFilter`，顺序在 `TraceIdFilter` 之后）负责白名单判定与 Token/服务凭证解析并建立 `AuthContext`；新增 `AuthInterceptor` 聚合到 `WebMvcConfigurer`，负责强制改密拦截与 `ADMIN` 角色校验（基于自定义注解 `@RequireRole`）。
- **理由**：现有模块未使用 Spring Security，Boot 4.2 下引入 Security 链会改变 401/403 响应形态、`CorsFilter` 顺序和错误体，与「统一信封 + 业务码」契约冲突；自研过滤器体量小、行为可测。
- **备选**：完整 Spring Security（放弃：过度设计，错误体与 CORS 需大量定制）；JWT（放弃：无法服务端即时吊销，与「停用即失效」规格冲突）。

### D2. 会话模型：不透明 Token + 数据库会话表

- **选择**：登录成功生成 32 字节随机串（Base64URL），DB 只存 `SHA-256(token)`、`user_id`、`expires_at`、`created_at`、`revoked_at`；每次请求按摘要查会话并校验过期/撤销。默认有效期 8 小时，不滑动续期。
- **理由**：无 Redis 强依赖（rdmp 目前只依赖 MySQL），满足即时吊销；摘要存储使库泄露不等于会话泄露。
- **备选**：Redis 会话（放弃：新增基础设施依赖，与 rdmp 单库部署不符）；内存会话（放弃：重启即全员掉线且多实例不一致）。

### D3. 身份解析优先级

顺序固定为：

1. `Authorization: Bearer <token>` 命中有效会话 → 身份 = 该会话用户，**忽略** `X-User-Id`。
2. 无 Bearer 但携带有效内部服务凭证（`X-Internal-Token` 与配置值常量时间比较）→ 身份 = `X-User-Id`（为空则 `anonymous`），标记 `trustedInternal=true`。
3. 都没有 → 401 `code=1013`（白名单路径除外）。

`TraceIdFilter` 保持原位但不再直接信任 `X-User-Id`：改为在 `AuthFilter` 建立身份后由 `AuthContext` 回填 `TraceContext.userId`；`Services.operator()` 改读 `AuthContext`。

### D4. 错误码扩展

在现有 1001–1010 基础上新增：`1011` 登录失败、`1012` 账号停用、`1013` 未认证、`1014` 原密码错误、`1015` 需改密、`1016` 无权限、`1017` 登录名重复、`1018` 最后管理员保护。`GlobalExceptionHandler` 增加：`1013`→401、`1015`/`1016`→403、`1017`→409，其余按现有规则。

### D5. 数据模型

```sql
t_sys_user(
  id BIGINT PK AUTO, username VARCHAR(64) UK, password_hash VARCHAR(100),
  display_name VARCHAR(64), role VARCHAR(16) /* ADMIN|USER */, status TINYINT /*1 启用 0 停用*/,
  must_change_password TINYINT, version INT, last_login_at DATETIME(3),
  created_by, updated_by, created_at, updated_at)
t_sys_login_session(
  id BIGINT PK AUTO, user_id BIGINT, token_hash VARCHAR(64) UK,
  expires_at DATETIME(3), revoked_at DATETIME(3) NULL, created_at DATETIME(3),
  KEY idx_user_id(user_id))
```

- 不对需求/评论/历史表加外键，`reporter`/`author`/`operator` 继续存 `username` 字符串，保证历史数据兼容。
- 新增 `scripts/mysql/05_user_auth.sql`（幂等：`CREATE TABLE IF NOT EXISTS` + `INSERT ... SELECT ... WHERE NOT EXISTS` 初始化 `admin`），并在 `01_schema.sql` 追加同样两张表保证新库直接可用；compose 挂载列表增加 05。
- 内置账号哈希不写死在 SQL：`05_user_auth.sql` 仅幂等插入 `admin` 与 `user01`～`user05` 六个占位行（`password_hash=''`、`must_change_password=1`）；应用启动时 `UserInitializer` 为仍为空哈希的账号回填 BCrypt——`admin` 取 `rdmp.auth.admin-initial-password`（默认 `123456`，生产用环境变量覆盖），五个普通用户统一 `123456`。已有哈希的账号一律跳过，保证重启不覆盖改密结果。

### D6. 密码与 Token 安全

- BCrypt（`spring-security-crypto` 单一依赖，强度 10）；`PasswordPolicy` 校验：8–64 位且同时含字母与数字。
- Token：`SecureRandom` 生成，登录响应只出现一次；日志与审计仅记录用户名/用户 ID、`traceId`、结果。
- 登录失败统一文案「登录名或密码错误」，账号不存在与密码错误走同一分支（对不存在的账号也执行一次 BCrypt 比较，避免时序差异）。

### D7. 服务凭证与内部调用

- rdmp 配置 `rdmp.auth.internal-token`（默认空 = 关闭内部通道）；Graph/Runtime 新增同名配置项（`workflow-tools.rdmp-internal-token`、`agent.tools.rdmp.internal-token`），有值时在出站请求加 `X-Internal-Token`。
- 白名单仅：`POST /api/v1/auth/login`、`GET /actuator/health`、`GET /actuator/info`、`/error`。MCP 端点（`/mcp/**`）不在此白名单，需内部凭证或会话；`McpToolCallContext.userId()` 改读 `AuthContext`。

### D8. 前端会话与页面

- 新增 `src/auth/`：`session.ts`（Token 与用户摘要存 `sessionStorage`，提供 `getToken/getUser/setSession/clear`）、`api.ts`（login/logout/me/change-password）、`authGuard.ts`（启动与 401 处理）。
- `http.ts`：`commonHeaders` 注入 `Authorization`；`response.status === 401` 或 `code===1013` 时调用 `onUnauthorized` 回调清理会话；`X-User-Id` 不再由前端注入。
- `App.vue`：未登录渲染 `LoginView`；`mustChangePassword` 时渲染 `ChangePasswordView`；否则渲染外壳。`?view=users` 加入 `ViewName`，非 ADMIN 显示无权限。移除 `RequirementsView` 的手工用户切换，`rdmp/store.ts` 的 `userId` 改从会话派生。
- 登录页与改密页沿用 `web-console-redesign` 的设计 token，保证视觉一致。

### D9. 强制改密与最后管理员保护

- `AuthInterceptor` 在 `preHandle` 检查 `mustChangePassword && !isAuthSelfPath` → 403 `1015`；`/auth/me`、`/auth/change-password`、`/auth/logout` 豁免。
- `UserService` 的停用/降级/重置密码在事务内校验「操作后仍存在启用 ADMIN」，否则 `1018`；并发场景依赖 `version` 乐观锁 + 唯一约束兜底。

## Risks / Trade-offs

- [每请求查库校验会话] → 会话表按 `token_hash` 唯一索引命中，单行主键级查询；后续可加本地短 TTL 缓存，但吊销需同步失效。
- [内部凭证为静态共享密钥] → 仅服务间内网使用，默认关闭；泄露面等同现状（原本无鉴权），后续可换 mTLS。
- [前端 Token 存 sessionStorage] → 关闭标签即失效，XSS 风险与现状 localStorage 相当；不采用 localStorage 以缩小暴露窗口。
- [`web-console-redesign` 未合入] → 本变更任务 6.x 明确在其归档后实施；若顺序颠倒需手工合并 `App.vue`。
- [SQL 占位 admin 行被直接登录] → 空哈希账号在 `AuthService.login` 中视为不可登录（返回 1011），只有 `AdminInitializer` 回填后才可登录。
- [Graph/Runtime 未配置凭证] → rdmp 开启鉴权后其调用将 401；部署清单要求三处同时配置，`application-*.yml` 提供环境变量占位。

## Migration Plan

1. 执行 `scripts/mysql/05_user_auth.sql`（旧库）或重建（新库自动含表）；compose 挂载新增 05。
2. 按需配置 `RDMP_ADMIN_INITIAL_PASSWORD`（缺省 `123456`）与 `RDMP_INTERNAL_TOKEN`，部署 rdmp；首次启动回填 `admin` 与 `user01`～`user05` 的初始密码哈希。
3. 为 Graph 配置 `WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN`、Runtime 配置 `RDMP_INTERNAL_TOKEN`，重启两服务。
4. 发布前端；用户使用 admin/初始密码登录并被强制改密，再创建普通用户。
5. 回滚：回退代码与前端即可，用户/会话表保留不影响旧逻辑；已改密的 admin 需记录新密码。

# Tasks

## 1. 数据库与配置基线

- [x] 1.1 新增 `scripts/mysql/05_user_auth.sql`：幂等创建 `t_sys_user`、`t_sys_login_session`，并插入 `admin`（ADMIN）与 `user01`～`user05`（USER）六个占位账号；验证连续执行两次退出码为 0 且六个账号不重复。
- [x] 1.2 同步更新 `scripts/mysql/01_schema.sql` 与 `docker-compose.yml`：新库直接包含两张表，compose 按序挂载 `05_user_auth.sql`；验证空数据卷初始化后存在 6 个启用账号。
- [x] 1.3 在 `echannel-agent-rdmp/pom.xml` 增加 `spring-security-crypto`（仅密码哈希），在 `application.yml` 增加会话 TTL、内部 Token、管理员初始密码配置；验证 `mvn -pl echannel-agent-rdmp -am compile` 通过。
- [x] 1.4 新增 `UserInitializer`：启动时为空哈希的六个内置账号回填 BCrypt，`admin` 取 `RDMP_ADMIN_INITIAL_PASSWORD`（缺省 `123456`），五个普通用户统一 `123456`，已有哈希不覆盖；验证重复启动不重置已修改密码。

## 2. 认证与会话后端（rdmp）

- [x] 2.1 新增用户/会话实体与 Mapper（`SysUser`、`SysLoginSession` 及对应 Mapper）；验证 MyBatis-Flex 映射字段与 DDL 一致且模块测试上下文可装配。
- [x] 2.2 新增 `PasswordPolicy` 与 `PasswordEncoder` 配置：密码 8–64 位且含字母和数字，使用 BCrypt；验证合法/弱密码单元测试覆盖边界。
- [x] 2.3 实现 `AuthService` 登录、退出、当前用户、修改密码：随机 Token、仅存 SHA-256 摘要、统一登录失败文案、改密撤销其他会话；验证服务层单测覆盖成功、错误密码、停用、弱新密码和会话撤销。
- [x] 2.4 新增 `AuthController`：`POST /api/v1/auth/login`、`POST /logout`、`GET /me`、`POST /change-password`，全部返回统一信封；验证 MockMvc 契约测试覆盖 200/400/401 与响应字段。
- [x] 2.5 新增 `AuthContext`、`AuthFilter`、`AuthInterceptor` 与 `@RequireRole`：白名单仅登录、health/info、error；Bearer Token 优先，内部凭证次之，未认证返回 401/1013，强制改密返回 403/1015，ADMIN 校验返回 403/1016；验证过滤器/拦截器单元测试覆盖无 Token、过期、撤销、伪造头和角色不足。
- [x] 2.6 调整 `TraceIdFilter`、`Services.operator()` 与 `McpToolCallContext` 身份来源：身份取 `AuthContext`，仅受信内部通道接受 `X-User-Id`，普通 Token 请求忽略该头；验证现有需求创建/评论/审批测试的操作人断言改用认证身份后通过。
- [x] 2.7 扩展 `GlobalExceptionHandler` 与错误码：1011→401、1012→401、1013→401、1014→400、1015→403、1016→403、1017→409、1018→400；验证错误映射测试覆盖全部新增码且响应不泄露堆栈/SQL。

## 3. 用户管理后端（rdmp）

- [x] 3.1 实现 `UserService.page`：按用户名/显示名/状态/角色过滤分页，返回不含密码哈希的用户视图；验证服务层测试覆盖过滤、分页和敏感字段不返回。
- [x] 3.2 实现管理员创建用户：用户名唯一、显示名/角色校验、初始密码策略、`mustChangePassword=true`；验证重复用户名返回 1017，弱密码/非法角色返回 1006。
- [x] 3.3 实现编辑用户、启停与重置密码：乐观锁 1005、停用/重置后撤销目标会话、最后启用 ADMIN 保护 1018；验证事务回滚、旧 Token 失效和最后管理员保护测试。
- [x] 3.4 新增 `UserController`（`/api/v1/users`）并加 `@RequireRole(ADMIN)`：分页、创建、编辑、启停、重置密码；验证 MockMvc 测试覆盖 ADMIN 成功、USER 403/1016、匿名 401/1013。
- [x] 3.5 增加安全审计日志：登录成功/失败、退出、改密、重置密码记录用户与 traceId，不记录明文密码、完整 Token、Authorization；验证日志断言测试确认敏感字段不出现。

## 4. 内部服务兼容

- [x] 4.1 在 Graph 的 `RequirementWorkflowToolsProperties` 与 `RdmpRequirementWorkflowTools` 增加可配置 `rdmp-internal-token`，有值时为 RDMP 请求注入 `X-Internal-Token`，保留 `X-User-Id`；验证 Graph 模块单测断言两个头均按配置发送、未配置时不发送凭证头。
- [x] 4.2 在 Runtime 的 `RdmpProperties` 与 `RdmpClient` 增加 `internalToken`，为所有 RDMP 调用注入内部凭证；验证 `RdmpClientTest` 覆盖请求头和 401 错误转换。
- [x] 4.3 更新 Graph/Runtime 的 `application.yml` 与本地 profile：使用 `WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN`、`RDMP_INTERNAL_TOKEN` 环境变量占位；验证配置绑定测试或启动上下文测试通过。
- [x] 4.4 核对网关 `/api/rdmp/**` 路由与 CORS 无需放行 Authorization 之外的特殊头；验证经网关携带 Bearer Token 可访问 RDMP，`X-Internal-Token` 不要求浏览器暴露。

## 5. 前端登录、会话与用户管理

- [x] 5.1 新增 `src/auth/session.ts` 与 `src/auth/api.ts`：Token/用户摘要持久化、登录、退出、当前用户、改密接口及类型；验证 `npm run typecheck` 通过。
- [x] 5.2 改造 `src/api/http.ts`：自动注入 `Authorization`，移除默认 `X-User-Id: anonymous`，401/1013 时清理会话并通知应用回登录页；验证 HTTP 单测或手工网络断言覆盖 Token 注入和 401 清理。
- [x] 5.3 新增 `LoginView.vue` 与 `ChangePasswordView.vue`：登录表单、错误提示、强制改密表单、密码策略提示；验证浏览器手工流程覆盖登录失败、`123456` 首次登录强制改密、改密成功进入系统。
- [x] 5.4 改造 `App.vue` 外壳门禁：未登录显示登录页，改密状态显示改密页，已登录显示控制台；保留 `view`、`workflowId` 等深链，新增 `users` 视图；验证未登录访问 `?view=requirements&workflowId=x`，登录后回到相同深链。
- [x] 5.5 新增 `UsersView.vue` 与 `src/api/users.ts`：用户表格、查询、新建、编辑、启停、重置密码；非 ADMIN 显示无权限；验证 ADMIN 可完成全部操作，USER 访问 `?view=users` 看不到数据和表单。
- [x] 5.6 调整 `rdmp/store.ts` 与 `RequirementsView.vue`：当前用户名从认证会话派生，移除手工输入/切换用户控件，顶栏或侧栏展示当前用户、修改密码和退出；验证需求创建、评论、审批使用登录用户名，退出后后退不能看到受保护数据。
- [x] 5.7 若 `web-console-redesign` 已合入，将登录页、用户管理导航和当前用户菜单接入其侧栏/token；若未合入，先基于当前 `App.vue` 实现并在合并检查清单记录冲突点；验证 `npm run build` 通过。

## 6. 集成验证与文档

- [ ] 6.1 运行 `mvn -pl echannel-agent-rdmp -am test`，并运行 Graph/Runtime 受影响模块测试；验证全部通过，新增认证、用户管理、内部调用测试无回归。
- [x] 6.2 运行 `npm run build`；验证 Vue 类型检查与生产构建成功。
- [x] 6.3 使用空 MySQL 卷按 `01→05` 初始化并启动 RDMP，验证 `admin`/`user01`～`user05` 均可用 `123456` 登录且强制改密；验证旧库执行 `05_user_auth.sql` 后原需求数据与操作人字段不变。
- [x] 6.4 执行端到端冒烟：未登录 401、登录、改密、创建/查询需求、用户 CRUD/停用/重置、退出旧 Token 失效；验证响应均为统一信封且关键审计日志不含密码/Token。
- [x] 6.5 更新 `README.md` 或部署文档：默认账号、首次改密、`RDMP_ADMIN_INITIAL_PASSWORD`、`RDMP_INTERNAL_TOKEN` 及 Graph/Runtime 配套变量；验证文档中的启动与验证命令可直接执行。

## 合并检查清单与验证记录

- `web-console-redesign` 已合入当前工作树：登录/改密门禁与 `App.vue` 的侧栏外壳（`ShellSidebar` / `ShellTopbar`）已合并，`home/modules.ts` 的 `NAV_ITEMS` 以 `adminOnly: true` 控制用户管理入口；冲突点集中在 `App.vue`、`home/modules.ts`、`rdmp/store.ts`、`style.css`，合并后 `npm run build` 通过。
- 验证记录：
  - `mvn -pl echannel-agent-rdmp -am package`（含 70 项测试）通过；`mvn -pl echannel-agent-graph -am test` 通过。
  - Runtime 模块单测受私服 `cmcc-devops` 依赖不可达阻塞（`jedis:7.4.1` / `agentscope-harness:2.0.5` 无法解析），待依赖可用环境复测，因此 6.1 暂不勾选。
  - 空 MySQL 卷按 `01→05` 首启 + RDMP 启动后 6 个账号 `password_hash` 回填 60 位 BCrypt；重启不重置已修改密码；浏览器实测登录失败、`123456` 首次登录强制改密、改密后回到 `?view=requirements&workflowId=x`、ADMIN 用户列表与 USER 无权限页、退出回到登录页。
  - HTTP 端到端冒烟覆盖未登录 401/1013、伪造 `X-User-Id`、强制改密 403/1015、角色 403/1016、重复登录名 409/1017、最后管理员 400/1018、乐观锁 409/1005、重置/停用会话撤销、内部凭证透传；审计日志不含明文密码与 Token。
  - 修复：用户更新/启停返回旧 `version`（改为回读最新行）、`SysUser.createdAt` 被更新覆盖、登录返回旧 `version`、MySQL 初始化脚本中文乱码（01/02/05 增加 `SET NAMES utf8mb4;`）。

## Workflow follow-up

- 实施完成并评审通过后，按项目流程归档 `add-rdmp-user-auth`，归档时将两份新能力规格与 `rdmp-requirement-management` 的 delta 同步到主规格。
- 归档前确认 `web-console-redesign` 的合并顺序，避免登录门禁、侧栏用户管理入口与外壳改版互相覆盖。

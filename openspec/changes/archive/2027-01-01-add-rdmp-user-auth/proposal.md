# Proposal

## Why

RDMP 目前没有账号、登录或权限边界：前端固定以 `anonymous` 或可随意修改的 `X-User-Id` 标识身份，任何能访问 8084/网关的调用方都可以读写需求、字典及管理接口。需要建立可追溯的登录身份和最小用户管理能力，避免需求提出人、评论作者、审批人与操作历史被伪造。

## What Changes

- 新增 RDMP 账号登录、退出、当前用户查询和修改本人密码；登录成功后签发服务端可失效的不透明 Token，前端通过 `Authorization: Bearer <token>` 访问接口。
- 除登录、健康检查等明确白名单外，RDMP 的 `/api/v1/**` 接口 SHALL 要求有效认证；用户管理接口仅 `ADMIN` 可调用，其余已登录用户保留现有需求、评论、历史、字典和统计能力。
- 新增管理员用户管理：分页查询、创建用户、编辑显示名与角色、启用/停用、重置密码；停用或重置密码后撤销该用户已有会话，不物理删除用户以保留业务历史引用。
- 首次部署内置 `admin` 管理员，并自动创建 `user01`～`user05` 五个普通用户；所有内置账号初始密码统一为 `123456`，首次登录强制修改密码后才能使用业务接口（`admin` 初始密码允许通过部署配置覆盖）。密码仅以 BCrypt 哈希存储，Token 仅以 SHA-256 摘要存储。
- 前端新增登录页、会话恢复、退出、修改密码和当前用户展示；移除手工填写/切换当前用户的入口。管理员可见「用户管理」视图并通过 `?view=users` 深链访问，非管理员访问时显示无权限。
- **BREAKING（API 访问控制）**：浏览器直接携带任意 `X-User-Id` 不再构成身份。携带用户 Token 时，操作人以 Token 对应账号为准；Graph/Runtime 等内部服务通过独立服务凭证调用 RDMP 时，才允许透传终端用户身份。缺少有效凭证的既有业务请求返回 HTTP 401 和统一响应信封。
- 不接入 LDAP/SSO，不实现注册、邮箱找回、组织/部门、细粒度菜单权限或物理删除用户；本次认证边界只覆盖 RDMP 服务及其前端入口，不改变 Agent、Graph、Runtime 自身的认证机制。

## Capabilities

### New Capabilities

- `rdmp-user-authentication`: RDMP 登录、服务端会话 Token、请求身份解析、本人密码修改、退出及内部服务凭证兼容。
- `rdmp-user-management`: 管理员对 RDMP 用户的查询、创建、编辑、启停、密码重置、内置管理员初始化及前端管理入口。

### Modified Capabilities

- `rdmp-requirement-management`: 新建需求的 `reporter` 与操作历史身份改由已认证账号或受信内部调用上下文确定，不再信任匿名请求头。

## Impact

- 后端主要集中在 `echannel-agent-rdmp`：新增认证/用户 Controller、DTO、Service、过滤器、实体、Mapper、配置与测试，并扩展统一异常处理；不把用户与认证代码放入 app、common 或 gateway。
- 数据库新增用户表和登录会话表，提供幂等迁移脚本及管理员初始化；现有需求、评论、历史表不增加外键约束，历史用户名字符串保持兼容。
- 前端 `echannel-agent-web` 新增认证 API、会话状态、登录/修改密码组件和用户管理视图，调整统一 HTTP 客户端、RDMP 用户状态及需求视图中的手工身份控件。
- `echannel-agent-graph` 与 `echannel-agent-runtime` 的 RDMP HTTP 客户端仅增加可配置内部服务凭证及请求头传递，不承载用户管理逻辑；网关现有 `/api/rdmp/**` 路由和路径重写不变。
- 新增 `spring-security-crypto`（仅密码哈希）依赖；不引入完整 Spring Security 过滤器链、JWT 或前端状态管理库。
- 与进行中的 `web-console-redesign` 在 `App.vue`、导航和当前用户区域存在重叠；实施时应基于其最终外壳接入登录与用户管理，避免覆盖未提交改动。

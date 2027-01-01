# rdmp-user-management Specification

## Purpose

为 RDMP 管理员提供账号生命周期管理和可审计的用户视图，同时通过内置管理员保证系统首次部署可登录、可维护。

## Requirements

### Requirement: 内置账号初始化

系统 SHALL 在数据库迁移或应用首次启动时确保存在以下启用账号：登录名为 `admin` 的 `ADMIN` 账号，以及 `user01`、`user02`、`user03`、`user04`、`user05` 五个 `USER` 角色账号。内置账号初始密码统一为 `123456`，其中 `admin` 的初始密码允许通过部署配置覆盖；所有内置账号首次登录 MUST 被要求修改密码。初始化 MUST 幂等，不得在重启后覆盖已存在账号的密码、角色、显示名或启停状态。

#### Scenario: 全新环境初始化

- **GIVEN** 用户表为空且未覆盖管理员初始密码
- **WHEN** 迁移和应用启动完成
- **THEN** 存在唯一启用的 `admin` 管理员和 `user01`～`user05` 五个普通用户，共 6 个账号；六个账号的初始密码均为 `123456` 的不可逆哈希，且 `mustChangePassword=true`

#### Scenario: 使用默认密码登录内置用户

- **WHEN** 使用 `user03` 和密码 `123456` 登录
- **THEN** 登录成功并返回角色 `USER` 与 `mustChangePassword=true`，在修改密码前不能访问业务接口

#### Scenario: 重启不覆盖已修改账号

- **GIVEN** 管理员或 `user01` 已修改密码并清除强制改密标记
- **WHEN** 应用再次启动
- **THEN** 这些账号的密码哈希、角色、状态、显示名和强制改密标记保持不变，也不重复创建同名账号

#### Scenario: 登录名唯一

- **WHEN** 并发初始化或重复执行迁移与启动
- **THEN** 不产生重复的 `admin` 或 `user01`～`user05` 账号，也不因唯一键冲突导致正常启动失败

### Requirement: 管理员分页查询用户

系统 SHALL 提供 `GET /api/v1/users`，仅允许 `ADMIN` 调用；支持按登录名、显示名、状态、角色进行过滤和分页，返回项 MUST NOT 包含密码哈希或 Token 信息。

#### Scenario: 管理员查询用户

- **WHEN** 管理员携带有效 Token 按关键词和页码查询用户
- **THEN** 返回 `code=0`、分页总数和用户摘要列表，每项包含 `id`、`username`、`displayName`、`role`、`status`、`mustChangePassword`、`lastLoginAt`、`createdAt`

#### Scenario: 普通用户查询被拒

- **WHEN** `USER` 角色调用 `GET /api/v1/users`
- **THEN** 返回 HTTP 403、`code=1016`，不返回用户列表

#### Scenario: 未登录查询被拒

- **WHEN** 未携带有效凭证调用用户列表
- **THEN** 返回 HTTP 401、`code=1013`

### Requirement: 管理员创建用户

系统 SHALL 提供 `POST /api/v1/users`，仅允许 `ADMIN` 创建用户；登录名全局唯一，创建时必须指定显示名和角色，初始密码符合密码策略并标记首次登录修改密码。

#### Scenario: 创建普通用户

- **WHEN** 管理员提交未占用的登录名、显示名、`USER` 角色和合法初始密码
- **THEN** 返回 HTTP 200/201 与新用户摘要，数据库保存密码哈希，`mustChangePassword=true`

#### Scenario: 登录名重复

- **WHEN** 使用已存在且未删除的登录名创建用户
- **THEN** 返回 HTTP 409、`code=1017`，不产生第二条同登录名记录

#### Scenario: 非法角色或弱密码

- **WHEN** 角色不是 `ADMIN`/`USER`，或初始密码不满足策略
- **THEN** 返回 HTTP 400、`code=1006`，不创建用户

### Requirement: 管理员编辑用户资料与角色

系统 SHALL 提供 `PUT /api/v1/users/{id}`，仅允许 `ADMIN` 修改显示名、角色和状态等资料；登录名创建后 MUST 不可修改，编辑请求 MUST 使用乐观锁版本或等价并发控制，防止覆盖他人修改。

#### Scenario: 修改显示名和角色

- **WHEN** 管理员提交有效用户 ID、当前版本、新显示名和新角色
- **THEN** 更新成功并返回最新用户摘要，版本递增

#### Scenario: 版本冲突

- **WHEN** 请求携带的版本与当前用户版本不一致
- **THEN** 返回 HTTP 409、`code=1005`，不覆盖最新资料

#### Scenario: 防止最后一个管理员被降级或停用

- **WHEN** 某操作会使系统不存在至少一个启用状态的 `ADMIN`
- **THEN** 操作返回 HTTP 400、`code=1018`，目标用户角色或状态保持不变

### Requirement: 管理员启用和停用用户

系统 SHALL 提供用户启用/停用操作；停用后该用户不能登录，其已有会话立即撤销。停用 MUST NOT 物理删除用户及其历史操作记录。

#### Scenario: 停用用户

- **WHEN** 管理员停用一个非最后管理员用户
- **THEN** 用户状态为停用，该用户现有 Token 后续访问返回 401，历史需求作者和评论记录仍保留

#### Scenario: 停用最后管理员被拒

- **WHEN** 管理员尝试停用当前唯一启用管理员
- **THEN** 返回 `code=1018`，账号仍保持启用

#### Scenario: 重新启用用户

- **WHEN** 管理员重新启用已停用用户
- **THEN** 用户可凭原密码或管理员重置后的密码登录，旧 Token 不会恢复

### Requirement: 管理员重置用户密码

系统 SHALL 提供 `POST /api/v1/users/{id}/reset-password`，仅允许 `ADMIN` 为目标用户设置临时密码；重置成功后撤销目标用户全部现有会话并设置 `mustChangePassword=true`。管理员 MUST NOT 通过该接口读取用户原密码。

#### Scenario: 重置普通用户密码

- **WHEN** 管理员提交合法新临时密码重置某用户
- **THEN** 返回成功，目标用户旧 Token 立即失效，可用新临时密码登录并被要求改密

#### Scenario: 重置最后管理员保护不适用锁死场景

- **WHEN** 管理员重置自己的密码
- **THEN** 操作允许，当前会话可被撤销并要求使用新密码重新登录；系统仍保留该管理员账号

#### Scenario: 非管理员重置被拒

- **WHEN** `USER` 角色调用重置密码接口
- **THEN** 返回 HTTP 403、`code=1016`，目标密码和会话不变

### Requirement: 用户管理前端界面

控制台 SHALL 仅向 `ADMIN` 展示「用户管理」导航和 `?view=users` 页面；页面提供查询、新建、编辑、启停和重置密码操作。非管理员直接访问该深链时 MUST 看到无权限提示，不得看到用户数据或可提交的管理表单。

#### Scenario: 管理员进入用户管理

- **WHEN** 管理员登录后打开 `?view=users`
- **THEN** 页面展示用户表格、查询条件、新增用户按钮及行内编辑、启停、重置密码操作

#### Scenario: 普通用户访问深链

- **WHEN** 普通用户打开 `?view=users`
- **THEN** 页面显示无权限状态，不请求或不展示用户列表数据

#### Scenario: 未登录访问受保护页面

- **WHEN** 未登录浏览器直接打开控制台任意业务深链
- **THEN** 页面展示登录页；登录成功后回到原请求视图，不丢失 `view` 与 `workflowId` 等查询参数

### Requirement: 登录页与会话状态

前端 SHALL 提供登录表单、登录错误提示、当前用户显示、修改密码入口和退出操作；认证 Token MUST 存储在浏览器本地受管键中，统一 HTTP 客户端为 RDMP 请求注入 Bearer Token，收到 401 时清理本地会话并展示登录页。

#### Scenario: 登录成功进入控制台

- **WHEN** 用户提交正确凭证且无需强制改密
- **THEN** 前端保存会话并进入原目标视图，后续 RDMP 请求自动携带 `Authorization`

#### Scenario: 强制修改密码

- **WHEN** 登录返回 `mustChangePassword=true`
- **THEN** 前端只展示修改密码界面；修改成功后重新加载当前用户并进入控制台

#### Scenario: Token 失效后重新登录

- **WHEN** 任意 RDMP 请求返回 `code=1013`
- **THEN** 前端清理失效会话、显示登录页并保留当前深链；重新登录成功后可回到该页面

#### Scenario: 退出登录

- **WHEN** 用户点击退出并确认
- **THEN** 前端调用退出接口、清理本地 Token 与用户状态并显示登录页，浏览器后退不能继续展示受保护数据

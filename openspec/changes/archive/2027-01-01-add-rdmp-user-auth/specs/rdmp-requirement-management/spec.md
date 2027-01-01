# Spec Delta

## MODIFIED Requirements

### Requirement: 需求创建不依赖项目

系统 SHALL 在创建需求时不再要求任何项目信息：创建请求体 MUST NOT 包含必填的项目标识；系统 MUST NOT 校验项目存在性或启用状态；创建成功 SHALL 返回编号 `REQ-YYYYMMDD-XXXX`、初始状态 DRAFT 与 `version=1`，`reporter` 取自已认证用户身份（缺省仅限受信内部服务传入的终端用户标识；匿名浏览器请求不得创建需求）。

#### Scenario: 不带项目信息创建需求

- **WHEN** 已登录用户提交仅含 `title="登录失败重试"` 的创建请求
- **THEN** 接口返回成功码 0，数据包含形如 `REQ-YYYYMMDD-XXXX` 的编号、状态 DRAFT、`version=1` 与当前登录用户名作为 `reporter`

#### Scenario: 标题缺失被拒

- **WHEN** 已登录用户提交不含 `title` 的创建请求
- **THEN** 接口返回错误码 1006 且不产生新需求记录

#### Scenario: 未登录不能创建需求

- **WHEN** 未认证调用方直接提交需求创建请求
- **THEN** 返回 HTTP 401、`code=1013`，不产生需求记录

#### Scenario: 内部服务代为创建需求

- **WHEN** 携带有效内部服务凭证并传 `X-User-Id=alice` 创建需求
- **THEN** 创建成功，`reporter` 为 `alice`

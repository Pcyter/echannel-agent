# Spec Delta

## MODIFIED Requirements

### Requirement: 前端不再提供项目管理入口

前端控制台 SHALL NOT 提供项目视图与任何项目管理入口；需求视图 SHALL NOT 包含项目列、项目下拉选择与项目过滤条件；新建需求 SHALL NOT 要求选择项目；需求状态统计卡 SHALL 展示全局口径计数。控制台缺省落地视图为精简工作台（`?view=home`，详见 `admin-dashboard-home` 能力），需求管理视图仍可经顶栏入口与 `?view=requirements` 深链完整进入，其既有行为不因缺省视图调整而改变。

#### Scenario: 顶栏无项目入口

- **WHEN** 用户打开前端控制台
- **THEN** 顶栏视图入口中不包含「项目」，工作台及需求、字典、流程、运维台入口可正常切换

#### Scenario: 新建需求无需选择项目

- **WHEN** 用户在需求视图打开新建需求弹层并填写标题后提交
- **THEN** 需求创建成功，列表与全局统计卡随之更新，页面上不存在项目选择控件

#### Scenario: 需求列表无项目列

- **WHEN** 用户查看需求列表
- **THEN** 列表列中不包含项目列，其余列与筛选控件保持可用

#### Scenario: 深链直达需求视图

- **WHEN** 用户访问带 `?view=requirements` 的地址
- **THEN** 控制台直接打开需求管理视图并按既有规则加载统计与列表，不先停留在工作台

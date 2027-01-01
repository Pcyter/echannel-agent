# Spec Delta

## MODIFIED Requirements

### Requirement: 运维台可经顶栏与深链进入

控制台顶栏 SHALL 提供「运维台」入口，当前在该视图时入口 MUST 隐藏自身；页面 SHALL 支持 `?view=status` 深链直达该视图，且不影响「工作台」及其它视图入口的可用性。

#### Scenario: 顶栏切换

- **WHEN** 用户在需求视图点击顶栏「运维台」
- **THEN** 页面切到运维台，顶栏不再显示「运维台」而保留「工作台」与其它视图入口

#### Scenario: 深链直达

- **WHEN** 用户访问带 `?view=status` 的地址
- **THEN** 控制台直接打开运维台，摘要与工具按接口事实加载，不先停留在工作台

#### Scenario: 从运维台返回工作台

- **WHEN** 用户在运维台点击顶栏「工作台」
- **THEN** 页面切回工作台，工作台各区块按接口事实加载

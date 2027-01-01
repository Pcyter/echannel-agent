# Spec Delta

## ADDED Requirements

### Requirement: 运维台可经侧栏与深链进入

控制台侧栏 SHALL 提供「运维台」入口并在当前处于该视图时高亮该项；页面 SHALL 支持 `?view=status` 深链直达该视图，且不影响侧栏其它视图入口的可用性。

#### Scenario: 侧栏切换

- **WHEN** 用户在需求管理视图点击侧栏「运维台」
- **THEN** 页面切到运维台，侧栏高亮「运维台」，「工作台」与其它视图入口保持可用

#### Scenario: 深链直达

- **WHEN** 用户访问带 `?view=status` 的地址
- **THEN** 控制台直接打开运维台，摘要与工具按接口事实加载，不先停留在工作台

#### Scenario: 从运维台返回工作台

- **WHEN** 用户在运维台点击侧栏「工作台」
- **THEN** 页面切回工作台，工作台各区块按接口事实加载

## REMOVED Requirements

### Requirement: 运维台可经顶栏与深链进入

**Reason**: 跨模块导航从顶栏迁移到侧栏，入口显隐规则改为当前项高亮。

**Migration**: 见同变更 ADDED 的「运维台可经侧栏与深链进入」；`?view=status` 深链保持不变。

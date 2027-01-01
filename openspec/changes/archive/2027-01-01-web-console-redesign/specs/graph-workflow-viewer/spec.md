# Spec Delta

## ADDED Requirements

### Requirement: 控制台提供流程视图页面与侧栏入口

控制台前端 SHALL 提供进入流程视图的侧栏入口，页面 SHALL 同时呈现流程结构图与所选流程实例的执行轨迹，并允许按流程实例标识查询；入口与页面的呈现 SHALL 与控制台统一视觉与交互（见 `web-console-shell`）一致。

#### Scenario: 从侧栏进入流程视图

- **WHEN** 用户在控制台侧栏点击「流程视图」入口
- **THEN** 主区域切换为流程视图页面，展示流程结构图，并可经侧栏返回需求管理视图

#### Scenario: 按实例标识查看轨迹

- **WHEN** 用户在流程视图页面输入一个流程实例标识并查询
- **THEN** 页面按顺序列出该实例的执行轨迹，点击某一步可查看该步的状态快照

## REMOVED Requirements

### Requirement: 控制台提供流程视图页面与入口

**Reason**: 流程视图入口从顶栏迁移到侧栏，画面呈现统一到 `web-console-shell` 的视觉变量。

**Migration**: 见同变更 ADDED 的「控制台提供流程视图页面与侧栏入口」；`?view=graph` 与 `workflowId` 查询行为不变。

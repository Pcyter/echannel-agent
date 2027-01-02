# Spec Delta

## MODIFIED Requirements

### Requirement: 控制台采用侧栏导航外壳

控制台 SHALL 以左侧深色侧栏作为唯一的跨模块导航，按序提供「工作台、需求管理、字典维护、流程视图、运维台、模型管理、用户管理、AI 助手」入口并高亮当前视图，其中「模型管理」与「用户管理」仅管理员可见；与并行交付的「全局技能」入口共存时，「模型管理」MUST 保持在「运维台」之后、管理员区其他入口之前。用户点击任一入口 MUST 在主区域切换到对应视图且不整页刷新，侧栏保持可见。

#### Scenario: 点击侧栏切换视图

- **WHEN** 用户在任一视图点击侧栏中另一个入口
- **THEN** 主区域切换为该入口对应的视图，选中高亮移动到该项，页面不发生整页刷新

#### Scenario: 七个入口齐全且顺序固定

- **WHEN** 管理员登录进入控制台
- **THEN** 侧栏在「运维台」之后显示「模型管理」，当前视图对应项带选中标识；若并行变更已加入「全局技能」，该入口位于管理员区内且不改变模型管理的相对位置

#### Scenario: 非管理员不显示用户管理入口

- **WHEN** 普通用户登录进入控制台
- **THEN** 侧栏不显示「模型管理」与「用户管理」，且访问 `?view=models` 或 `?view=users` 时显示无权限提示

#### Scenario: 顶栏不再承担跨模块导航

- **WHEN** 控制台任意视图加载完成
- **THEN** 顶栏不渲染跨模块的文字链接列表，跨模块导航只出现在侧栏

### Requirement: 视图深链与回退

控制台 SHALL 支持 `?view=home`、`?view=requirements`、`?view=dicts`、`?view=graph`、`?view=status`、`?view=models`、`?view=users`、`?view=ai` 深链直达对应视图（并行变更新增的 `?view=skills` 同样保留）；`view` 缺失或取值未识别时 MUST 回退工作台；`graph` 视图 MUST 继续支持 `workflowId` 参数；未登录与强制改密阶段 MUST NOT 改写 URL。

#### Scenario: 深链直达 AI 助手视图

- **WHEN** 用户访问带 `?view=ai` 的地址
- **THEN** 控制台直接打开 AI 助手整页视图，侧栏「AI 助手」高亮

#### Scenario: 既有深链保持有效

- **WHEN** 用户访问带 `?view=status` 的地址
- **THEN** 控制台直接打开运维台，不先停留在工作台

#### Scenario: 深链直达模型管理

- **WHEN** 管理员访问带 `?view=models` 的地址
- **THEN** 控制台直接打开模型管理视图，侧栏「模型管理」高亮；普通用户访问同地址时显示无权限提示

#### Scenario: 未识别取值回退工作台

- **WHEN** 用户访问带 `?view=unknown` 的地址
- **THEN** 控制台展示工作台并高亮侧栏「工作台」，不出现空白页或报错

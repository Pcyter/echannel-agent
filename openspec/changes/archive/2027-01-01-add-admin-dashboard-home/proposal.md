# Proposal

## Why

控制台当前默认落在「需求管理」列表页，缺少一屏掌握全局的管理首页：需求分布与运行概况分散在需求、运维台两个视图中。同时现有顶栏仅在 640px 以下隐藏一句提示文案，窄屏与 AI 抽屉让位场景下的布局缺少系统安排。工作台只做「看」的事，不重复顶栏已有的模块入口，也不在首页复制需求列表与编辑功能，保持首页精简。

## What Changes

- 新增控制台默认首页「工作台」（`?view=home`），仅包含数据看板：
  - 需求状态统计：复用 `GET /api/rdmp/api/v1/requirements/stats`，按接口返回状态展示状态卡与纯 CSS 分布条（不引入图表库）。
  - 运行概况：复用 `/api/v1/admin/health/summary` 与 `/api/v1/admin/tools`，展示五项摘要与注册工具总数/只读/写操作计数，与运维台同口径。
- 工作台不提供功能模块导航卡片、需求列表与新建/编辑入口：模块切换统一由顶栏承担，需求列表、新建与详情编辑留在需求管理视图，避免与顶栏功能入口冲突。
- 调整 `App.vue` 外壳：默认视图由 `requirements` 改为 `home`；顶栏新增「工作台」入口并遵循当前视图隐藏自身的既有模式；`?view=` 深链新增支持 `home`，未识别值与缺省均落 `home`，其它视图深链行为不变；需求管理顶栏入口文案由「返回需求」统一为「需求管理」。
- 看板响应式基线：看板栅格与卡片网格在 1200/768px 断点及 AI 抽屉让位（容器查询）时自动降列；窄屏无整页横向溢出；顶栏在窄屏换行。
- 需求视图新建弹层宽度改为 `min(560px, 92vw)`，详情抽屉在 <768px 全宽。
- 新建需求逻辑抽取为 `useRequirementCreate` 组合式函数，由需求管理视图使用，表单、校验与工作流审批口径保持不变。
- 统一多数据源失败降级：看板两个区块独立加载、独立错误提示与局部重试，任一接口失败只影响对应区块，MUST NOT 用占位值或缓存伪造补齐（沿用 `ops-console-view` 既有契约）。
- 不新增/修改任何后端接口、数据库表或权限模型；不引入新的前端依赖。

## Capabilities

### New Capabilities

- `admin-dashboard-home`: 控制台精简工作台首页的行为契约——默认落地与深链、顶栏入口、不与顶栏重复的首页边界、需求统计与运行概况看板、区块独立降级与响应式布局。

### Modified Capabilities

- `ops-console-view`: 顶栏新增「工作台」入口后仍保留「运维台」入口且当前视图隐藏自身；深链集合新增 `?view=home`，`?view=status` 行为不变。
- `rdmp-requirement-management`: 需求管理视图不再是控制台缺省落地视图（缺省改为工作台），但 `?view=requirements` 深链、顶栏入口与该视图全部既有行为保持不变。

## Impact

- 前端 `echannel-agent-web`：
  - 新增 `src/views/HomeView.vue`、`src/components/home/StatsBoard.vue`、`src/components/home/OpsBoard.vue`、`src/home/useMediaQuery.ts`。
  - 修改 `src/App.vue`：`ViewName` 增加 `home`、默认值与深链解析、顶栏入口与窄屏换行。
  - 新增 `src/rdmp/useRequirementCreate.ts`，`src/views/RequirementsView.vue` 改为调用该 composable；`src/views/RequirementDrawer.vue` 窄屏全宽。
  - 复用 `src/api/rdmp.ts`、`src/api/client.ts`、`src/rdmp/store.ts`；无新增依赖。
- 后端、网关、部署：无变更；无新增依赖与环境变量。
- 测试：`vue-tsc` 类型检查、`npm run build` 与浏览器端到端/响应式验证。

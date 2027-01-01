# Design

## Context

- 前端 `echannel-agent-web` 为 Vue 3 + TypeScript + Element Plus 单页应用，无路由库：`App.vue` 用 `activeView` 状态在 `HomeView` / `RequirementsView` / `DictsView` / `GraphWorkflowView` / `StatusView` 间切换，`onMounted` 解析 `?view=` 深链。
- 状态管理为 `src/rdmp/store.ts` 的轻量 reactive store（当前用户、字典缓存），项目明确不引入 pinia（ADR-20261213-12）。
- 可复用接口（均无需后端改动）：`requirementStats()`（8 状态全局计数）、`api.summary()` 与 `api.tools()`（运维只读端点）；需求列表/新建/编辑/流转继续留在需求管理视图（`RequirementsView` + `RequirementDrawer`）。
- 既有响应式资产：`style.css` 已有 `--ai-drawer-w` 让位与 `body.ai-drawer-open` 容器查询。

## Goals / Non-Goals

**Goals:**

- 工作台首页只承载数据看板，模块切换交给顶栏，避免两处入口重复。
- 看板零后端改动、零新依赖（不引图表库），各区块独立加载与局部降级。
- 窄屏与 AI 抽屉让位下布局不溢出；需求弹层/抽屉在窄屏可用。
- 新建需求逻辑单一实现，供需求管理视图使用。

**Non-Goals:**

- 不在工作台放功能模块导航卡片、需求列表、新建/编辑入口。
- 不新增后端模块注册表、聚合首页接口或任何新端点。
- 不引入图表库、路由库或 pinia。
- 不改动需求/字典/流程/运维各视图的既有业务行为与接口口径。

## Decisions

### D1 视图组织：`HomeView.vue` + 两个看板子组件

`src/views/HomeView.vue` 作为工作台容器，只组合 `src/components/home/StatsBoard.vue`（需求状态统计）与 `OpsBoard.vue`（运行概况）；需求列表、模块导航与新建/编辑入口均不进入首页。理由：顶栏已承担全部模块切换，首页再放一份模块卡片与需求列表既重复又增加首屏请求；精简后首页只发需求统计与运维摘要三组只读请求。

### D2 视图切换与深链：`App.vue` 集中解析，`home` 为缺省

- `src/home/modules.ts` 仅保留 `ViewName = 'home' | 'requirements' | 'dicts' | 'graph' | 'status'` 类型声明。
- `activeView` 初值 `'home'`；`onMounted` 解析 `?view=`，命中五个值之一则用之，其余或缺失落 `home`。
- 顶栏入口沿用「当前视图隐藏自身」模式，新增「工作台」按钮，五个入口任一时刻只显示另外四个；窄屏顶栏 `flex-wrap` 换行，不产生横向溢出。
- 不引入 vue-router：5 个视图仍由单一状态切换，改动面最小。

### D3 看板数据源与状态口径

- 需求统计：`requirementStats(userOptions())` 返回 `Record<string, number>`，按 `STATUS_CODES` 顺序只渲染接口实际返回的状态键，缺失状态不补值；合计为 0 显示空态文案而非异常宽度；分布条用 CSS flex 宽度实现。字典标签经 `loadCoreDicts()` + `dictLabel(DICT_STATUS, code)` 翻译，着色取 `dictColor`。
- 运行概况：`Promise.all([api.summary(), api.tools()])` 展示五项摘要与工具总数/只读/写操作数，字段缺失不渲染占位值。
- 各自持有 `loading/error` 状态；`@retry` 只重新请求本区块接口，整页「刷新」并行请求两块。

### D4 新建需求逻辑抽取（保留给需求管理视图）

将 `RequirementsView.vue` 中的新建表单、校验规则（含 `WORKFLOW_WRITE_ENABLED` 审批人必填）、直连提交、工作流两段式提交与审批中断卡状态抽取为 `src/rdmp/useRequirementCreate.ts`（`onChanged` 回调刷新调用方列表/统计）。首页已不承载新建，`RequirementsView.vue` 是当前唯一调用方；抽取后校验与提交行为保持不变。详情编辑仍由 `RequirementDrawer.vue` 承担。

### D5 响应式基线

- 工作台根节点 `container-type: inline-size`：容器宽度 ≥1100px 时需求统计与运行概况两列并排，否则单列；`@supports not` 下退回 `@media (min-width:1200px)`。AI 抽屉展开压缩主内容宽度时自动降为单列。
- 状态卡/摘要卡使用 `repeat(auto-fit, minmax(...))`，<768px 降为两列；模块已移除，无导航栅格。
- 需求视图新建弹层宽度 `min(560px, 92vw)`；`RequirementDrawer.vue` 通过 `useMediaQuery('(max-width: 767px)')` 在窄屏将 `el-drawer` 尺寸设为 `100%`，宽屏保持 640px。

### D6 不新增依赖

不引入 ECharts/Chart.js、vue-router、pinia；所有请求经 `src/api/http.ts` 统一出口（超时、traceId、`ApiError` 解包、`X-User-Id`），错误文案用 `errText`。

## Risks / Trade-offs

- [工作台只保留看板后，用户可能找不到新建入口] → 顶栏「需求管理」直达全部列表与新建/编辑；如后续需要快捷新建，可单独评估放回首页并补规格。
- [抽取 `useRequirementCreate` 改动 `RequirementsView.vue` 可能引入回归] → 表单与校验逐字迁移；已通过类型检查、构建与新建（直连 + 工作流）回归验证。
- [AI 抽屉让位与网格叠加导致降列不一致] → 看板两列并排仅由容器查询控制，媒体查询只作不支持容器查询时的兜底。

## Migration Plan

纯前端新增与重构，无数据迁移。部署即发布新前端构建产物；回滚为回退前端提交即可，后端与网关无变更。默认落地从需求页改为工作台属于可见行为变更，已在 `rdmp-requirement-management` 规格中记录并由 `?view=requirements` 深链与顶栏入口保留原入口。

## Open Questions

无。

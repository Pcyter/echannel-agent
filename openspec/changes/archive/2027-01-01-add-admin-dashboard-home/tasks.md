# Tasks

## 1. 外壳与导航基础

- [x] 1.1 在 `echannel-agent-web/src/App.vue` 将 `ViewName` 扩展为 `'home' | 'requirements' | 'dicts' | 'graph' | 'status'`，`activeView` 默认值改为 `'home'`；验证：无 `view` 参数打开页面时主区域渲染工作台。
- [x] 1.2 修改深链解析：`onMounted` 识别 `home`/`requirements`/`dicts`/`graph`/`status`，命中则切换，缺失或未识别值落 `home`；验证：访问 `?view=home`、`?view=requirements`、`?view=status`、`?view=unknown` 均符合规格场景。
- [x] 1.3 顶栏新增「工作台」按钮（当前为 home 时隐藏自身），保留其余四个入口与「当前视图隐藏自身」规则；窄屏（<768px）顶栏换行且不溢出；验证：视图间切换正常，375px 视口无横向页面溢出。
- [x] 1.4 `echannel-agent-web/src/home/modules.ts` 仅保留 `ViewName` 类型声明（模块注册表随首页精简移除）；验证：`npm run typecheck` 通过。

## 2. 新建需求逻辑抽取（需求管理视图使用）

- [x] 2.1 新建 `echannel-agent-web/src/rdmp/useRequirementCreate.ts`，从 `RequirementsView.vue` 迁移新建表单状态、校验规则（含 `WORKFLOW_WRITE_ENABLED` 审批人必填）、直连提交与工作流提交、审批中断卡状态，通过 `onChanged` 回调通知调用方；验证：类型完整且 `npm run typecheck` 通过。
- [x] 2.2 改造 `RequirementsView.vue` 使用该 composable 与 `WorkflowApprovalCard`，删除重复状态/函数，保留 `loadList`/`loadStats` 作为 `onChanged` 回调；验证：需求视图新建弹层校验一致，直连创建提交体正确、成功后弹层关闭、提示 reqCode、列表与统计刷新。
- [x] 2.3 验证工作流路径：需求视图提交 → 审批中断卡 → 批准落库/驳回不写入；验证：流程请求体与决策体正确，批准/驳回后弹层关闭、提示对应文案并刷新列表与统计。

## 3. 工作台看板

- [x] 3.1 新建 `src/views/HomeView.vue` 页面骨架，仅挂载需求统计与运行概况两个看板区块，挂载时并行触发加载；验证：页面只包含「数据看板」区块，`npm run typecheck` 通过。
- [x] 3.2 实现需求统计看板 `src/components/home/StatsBoard.vue`：调用 `requirementStats(userOptions())`，按接口返回状态键 + `dictLabel(DICT_STATUS)` 渲染状态卡与纯 CSS 分布条，合计为 0 显示空态；验证：计数逐键一致，未返回状态不补假值。
- [x] 3.3 实现运行概况区块 `src/components/home/OpsBoard.vue`：`Promise.all` 调用 `api.summary()` 与 `api.tools()`，展示五项摘要与工具总数/只读/写操作计数；验证：与运维台同接口同口径，字段缺失不渲染占位值。
- [x] 3.4 实现区块独立降级与局部重试：统计/运维各自 error/loading 与重试函数，整页刷新并行请求两块；验证：阻断 admin 接口时仅运行概况区显示「暂不可达」，点击重试只重发两条 admin 请求；阻断统计接口时仅统计区报错。

## 4. 响应式与弹层

- [x] 4.1 看板栅格按 1200px/768px 断点与容器查询降列；验证：1440px 两列并排、900px 单列、375px 单列且卡片内网格两列。
- [x] 4.2 窄屏无整页横向溢出；验证：375px 下 `document.documentElement.scrollWidth === window.innerWidth`。
- [x] 4.3 需求视图新建弹层宽度改为 `min(560px, 92vw)`，`RequirementDrawer` 在 <768px 全宽；验证：375px 下弹层与抽屉不超出视口、表单可完整填写。
- [x] 4.4 处理与 AI 助手抽屉让位（`body.ai-drawer-open`、`--ai-drawer-w`）的共存：1440px 下打开 AI 抽屉，工作台栅格由两列降为单列且不溢出，关闭后恢复。

## 5. 精简首页收口

- [x] 5.1 取消首页「最新需求」与「功能模块」区块，并移除首页新建需求按钮、新建弹层、流程审批卡与详情抽屉挂载；验证：工作台仅显示「数据看板」，无模块卡片、需求表格或新建按钮。
- [x] 5.2 删除 `src/components/home/ModuleNav.vue`、`src/components/home/LatestRequirements.vue`，移除 `modules.ts` 模块注册表、`App.vue` 的 `@navigate` 绑定与 `style.css` 中不再使用的 `.table-scroll`；验证：`npm run typecheck` 与 `npm run build` 通过，无残留引用。
- [x] 5.3 同步更新 `openspec/changes/add-admin-dashboard-home/` 的 proposal、design、specs、tasks 与两处 README，去除模块导航/最新需求/首页新建编辑的过期描述；验证：文档与实现一致，`openspec validate --strict` 通过。
- [x] 5.4 回归验证精简后的首页：顶栏四模块入口可达、工作台入口显隐正确、看板数据与降级行为不变、无控制台错误；验证：浏览器实测通过。

## 6. 集成验证与文档

- [x] 6.1 运行 `cd echannel-agent-web && npm run typecheck` 与 `npm run build`，修复全部类型/构建错误；验证：两条命令退出码均为 0。
- [x] 6.2 端到端手工回归：根路径默认进工作台 → 看板加载与失败降级 → 顶栏/深链往返 → 需求视图新建（直连与工作流各一次）→ 详情编辑/流转/评论 → 窄屏与 AI 抽屉布局；验证：对照 `admin-dashboard-home`、`ops-console-view`、`rdmp-requirement-management` 增量规格的每个场景逐项通过。
- [x] 6.3 更新 `echannel-agent-web/README.md` 与根 `README.md` 中控制台视图说明，补充工作台首页与 `?view=home`；验证：文档中的视图清单、深链参数与实现一致，无过期描述。

## Workflow follow-up

- 实现与验证全部完成后，评审通过可归档本变更（`openspec archive add-admin-dashboard-home`），归档后核对 `openspec/specs/admin-dashboard-home/spec.md` 生成且两个 modified 能力规格已合并更新。

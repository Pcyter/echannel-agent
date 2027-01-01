# Design

## Context

- 目标工程：`echannel-agent-web`，Vue 3 + Vite + TypeScript + Element Plus（`main.ts` 全量引入），入口 `src/main.ts` → `src/App.vue` + `src/style.css`，约 4900 行。
- 现状外壳（2027-01-01 22:45 核查）：`App.vue` 已由 `add-rdmp-user-auth` 接入登录门禁（`LoginView`、`ChangePasswordView`、`installAuthGuard`、`auth/session.ts`），`ViewName = 'home' | 'requirements' | 'dicts' | 'graph' | 'status' | 'users'`；`users` 仅管理员可见，深链 `?view=` 含 `users`，流程视图另带 `workflowId`；主区域仍为顶栏文字链 + 右下浮动 `AssistantDock`（内嵌 `ChatPanel.vue`）。
- 全局样式：`src/style.css` 以 `:root` 定义 `--bg/--card/--line/--text/--muted/--primary/--primary-soft/--danger/--ok/--warn/--radius` 等变量，多个视图与组件直接引用这些变量名。
- 既有接口（本次不得改动或新增）：`/api/rdmp/api/v1/**`（需求、字典）、`/api/graph/api/v1/**`（结构图、轨迹、工作流）、`/api/agent/api/v1/**`（对话流、插话、停止、会话历史、`admin/health/summary`、`admin/tools`）。
- 视觉来源：Ardot 画布「需求中枢 · 企业内部需求管理系统」（fileId `764370289924467`）6 个 1440×900 画板：工作台 `3:1`、需求管理 `3:347`、字典维护 `3:762`、流程视图 `3:1237`、运维台 `3:1584`、AI 助手 `3:1949`。
- 约束：本次为纯前端改版——不改后端、不加接口、不引入图表库/全局状态库/外网字体；无接口支撑的区块以「待接入」空态呈现。
- 文件冲突：`chat-input-streamline` 已归档，`ChatPanel.vue` 改动仍未提交；活动变更 `add-rdmp-user-auth` 已写入登录/改密/用户管理前端代码（`App.vue`、`modules.ts`、`api/http.ts`、`views/RequirementsView.vue`、`components/ChatPanel.vue` 等未提交）。本变更基于其最终外壳接入，不代为提交或覆盖其他变更的未提交代码。

## Goals / Non-Goals

**Goals:**

- 用左侧深色侧栏替换顶栏跨模块文字链，承载 7 个视图入口（含管理员可见的「用户管理」与「AI 助手」），`?view=` 增加 `ai` 并保持既有 6 个取值兼容。
- 保留登录/改密门禁与认证账户操作，仅对齐视觉与外壳衔接，不改变认证流程与权限规则。
- AI 助手从右下浮动抽屉改为独立整页视图（会话列表 / 对话主体 / 待接入的上下文栏）。
- 建立一套从 Ardot 画板抽取的设计 token，作为 CSS 变量全局生效并桥接 Element Plus 主题变量。
- 七个视图（含管理员可见的用户管理、登录/改密页视觉对齐）按设计稿的卡片层级重排，已有接口能支撑的区块展示真实数据，其余显示「待接入」。
- 宽屏（≥1024px）侧栏常驻、窄屏（<1024px）收起为可展开导航，不产生整页横向滚动。

**Non-Goals:**

- 不实现设计稿中需要新接口的数字看板（决策队列、趋势图、交付脉搏、团队动态、AI 风险表、流程瓶颈、告警与定时任务、字典引用计数等）。
- 不替换 Element Plus（表格、抽屉、弹窗、表单继续用 EP 组件，通过主题变量与局部样式对齐视觉）。
- 不实现设计稿里的产品名「需求中枢」、工作空间切换器、近期项目列表、版本号、全局搜索、通知铃铛、帮助按钮（无对应数据/身份来源，不做假控件）；侧栏底部当前用户区可展示已认证的 `displayName`（来自 `auth/session.ts`），不新增身份数据源。
- 不做暗色主题切换、国际化、移动端独立设计稿；不改任何写操作的业务行为。

## Decisions

### D1 外壳布局：CSS Grid 的侧栏 + 顶栏 + 主区

- `App.vue` 改为两列：232px 侧栏 + 右列（64px 顶栏 + 可滚动主区）；侧栏固定深色 `#0E1B17`，页面底 `#F4F3EE`，卡片 `#FFFFFF`。登录与强制改密阶段仍按既有 `booting / needsLogin / changingPassword` 渲染 `LoginView`、`ChangePasswordView`，不渲染侧栏外壳。
- 视图标识扩展为 `ViewName = 'home' | 'requirements' | 'dicts' | 'graph' | 'status' | 'users' | 'ai'`，导航项集中在 `src/home/modules.ts`（id、label、icon、adminOnly 的 `NAV_ITEMS` 常量），侧栏由它渲染，避免 App 模板里再写 7 个 `v-if` 按钮。
- `switchTo(view)` 仍只切响应式状态，并调用 `history.replaceState` 同步 `?view=`，使刷新保持当前视图；不新增路由库，不改写未登录/改密阶段的 URL。
- 备选：引入 vue-router —— 否决，单页 6 视图用 `?view=` 足够，新增依赖与改动面不划算。

### D2 深链取值：`status` 保留给运维台、`users` 保留给用户管理，新值 `ai`

- 既有 `home | requirements | dicts | graph | status | users` 不改名（README 与既有测试/文档都按此约定），AI 视图新增 `ai`。
- `resolveView` 逻辑不变：未识别或缺失回退 `home`；`graph` 的 `workflowId` 透传逻辑保持不变；非管理员访问 `?view=users` 的无权限提示沿用既有实现。

### D3 AI 助手整页化：新增 `AiView`，退役 `AssistantDock` 外壳

- 新增 `views/AiView.vue`：三栏布局——左栏复用 `ConversationSidebar.vue` 的会话列表能力，中栏复用 `ChatPanel.vue`，右栏为「待接入」占位。
- `AssistantDock.vue` 的浮动按钮、抽屉容器、body 让位变量（`--ai-drawer-w`、`ai-drawer-open`）与 `style.css` 中对应规则一并移除；`ChatPanel.vue` 只允许做容器适配的最小样式改动，不触碰对话逻辑（保持其已归档但未提交的改动不被覆盖）。
- 「每次进入视图新建会话」由 `AiView` 在挂载/进入时触发现有新建逻辑；具体承载点在 P6 开始时按 `ChatPanel`/`AssistantDock` 现状确认。
- 备选：给 `AssistantDock` 加 `embedded` 模式复用它 —— 会增加一个永远只在整页模式运行的分支，不如直接换壳清晰。

### D4 设计 token：新增 `src/styles/tokens.css`，并重映射既有变量名

- 新增 token 文件，声明设计稿色板与刻度（颜色、字号、行高、间距、圆角、阴影、过渡时长）：

  | 语义 | 变量 | 值 |
  |---|---|---|
  | 页面底 | `--c-paper` | `#F4F3EE` |
  | 卡片面 | `--c-surface` | `#FFFFFF` |
  | 主文字 / 次文字 / 弱文字 | `--c-ink` / `--c-ink-2` / `--c-ink-3` | `#13201C` / `#43514C` / `#7B8882` |
  | 描边 / 弱描边 | `--c-line` / `--c-line-soft` | `#E3E1D8` / `#EEECE6` |
  | 侧栏底 / 选中底 / 侧栏文字 / 弱文字 | `--c-side` / `--c-side-active` / `--c-side-text` / `--c-side-mute` | `#0E1B17` / `#1B332B` / `#A8B8B2` / `#62776F` |
  | 主色 / 深主色 / 浅底 / 更浅底 | `--c-accent` / `--c-accent-dark` / `--c-accent-soft` / `--c-accent-tint` | `#1F8A65` / `#146A4D` / `#E3F2EC` / `#EAF4EF` |
  | 琥珀（注意）/ 文字 / 浅底 | `--c-amber` / `--c-amber-text` / `--c-amber-soft` | `#C27A2C` / `#935917` / `#FBF0DE` |
  | 朱红（危险）/ 文字 / 浅底 | `--c-red` / `--c-red-text` / `--c-red-soft` | `#BF4B3F` / `#A23C31` / `#F9E7E4` |
  | 石蓝（信息）/ 文字 / 浅底 | `--c-blue` / `--c-blue-text` / `--c-blue-soft` | `#3E6FA8` / `#2F5F92` / `#E9F0F8` |
  | 薄荷（侧栏高亮）/ 深色卡底 | `--c-mint` / `--c-deep` | `#6FD3AA` / `#10231D` |

- 兼容策略：保留 `style.css` 既有变量名，把值重映射到新 token（`--bg: var(--c-paper)`、`--card: var(--c-surface)`、`--primary: var(--c-accent)`、`--primary-soft: var(--c-accent-soft)`、`--text: var(--c-ink)`、`--muted: var(--c-ink-3)`、`--line: var(--c-line)` 等），这样 10 个既有视图/组件不用一次性重写也能先换肤，随后逐页按 P2–P6 精修；新组件只用新 token。
- 字号阶梯（对应设计稿）：11 / 12 / 13 / 14 / 16 / 20 / 24 / 28px；圆角：6（标签/小控件）、10（按钮/输入）、14（卡片）、20（胶囊）；阴影：`0 1px 2px rgba(19,32,28,.06)`（卡片）、`0 18px 40px -24px rgba(19,32,28,.28)`（浮层/选中节点）；过渡 160–220ms。
- 备选：引入 Tailwind —— 否决，新增构建依赖且与既有 scoped CSS 混用成本高。

### D5 Element Plus：保留组件，变量桥接 + 局部覆盖

- 在 `tokens.css` / `style.css` 里覆盖 EP 主题变量：`--el-color-primary` → 主色、`--el-border-radius-base` → 10px、`--el-text-color-primary` → ink、`--el-border-color` → line、`--el-bg-color` → surface 等。
- 表格、抽屉、弹窗、表单的外观差异用组件级 `:deep()` 样式补齐，交互与可访问性交给 EP 既有实现。不在本次替换 `el-table`、`el-drawer`。

### D6 字体：不联网，本地栈优先

- 中文：`"PingFang SC", "Microsoft YaHei", "Noto Sans SC", system-ui, sans-serif`；数字/等宽：优先本地打包的 Geist / JetBrains Mono 子集（`src/assets/fonts`，仅拉丁与数字），缺失时回退 `ui-monospace, "Cascadia Mono", Consolas, monospace`。
- 明确不在 `index.html` 引任何在线字体链接。是否打包字体文件在 P0 评估体积后决定，只影响字形不影响规格。

### D7 「待接入」占位组件与清单

- 新增 `components/PendingBlock.vue`（props：`title`、可选 `hint`）：渲染卡片标题 + 虚线占位区 + 「待接入」标签，不发请求、无交互。
- 各页占位区块清单（只在既有真实数据区块之外追加，不替换真实数据）：

  | 视图 | 真实数据区块（保留） | 「待接入」占位区块 |
  |---|---|---|
  | 工作台 | 需求状态统计、运行概况与工具计数 | 待你决策、需求流转趋势、本周交付脉搏、团队动态 |
  | 需求管理 | 统计、筛选列表、详情/编辑/审批/评论/历史 | 待我处理等智能页签计数、验收标准清单、AI 评审预检 |
  | 字典维护 | 字典类型与字典项 CRUD、启停 | 层级、引用计数、变更日志、被引用统计 |
  | 流程视图 | Mermaid 结构图、轨迹查询与快照 | 节点配置、版本历史、瓶颈统计、在途/阻塞计数 |
  | 运维台 | 运行摘要五项、工具权限清单、刷新 | 请求量/响应时间曲线、告警、定时任务、服务健康度、值班日历 |
  | AI 助手 | 会话列表、对话主体（流式/插话/停止/工具授权/历史） | 上下文栏（已引用需求、知识来源、分析统计、优先建议与免责声明） |
  | 用户管理 | 已落地的用户分页、创建/编辑/启停/重置密码（仅视觉与外壳对齐，不改行为） | 无（设计稿新增两页中的用户管理已由 `add-rdmp-user-auth` 提供接口支撑） |

### D8 响应式：断点 1024px

- `≥1024px`：侧栏 `position: sticky` 常驻 232px；`<1024px`：侧栏变为 `position: fixed` 抽屉（`transform: translateX(-100%)` 隐藏，顶栏加菜单按钮打开，遮罩/Esc/选中项关闭）。
- 1440 设计稿按弹性栅格还原（`grid-template-columns` + `minmax(0, 1fr)`），不写死 1440 像素绝对定位，避免真实窗口宽度不同时错位；允许与画板存在像素级差异。

### D9 品牌与文案

- 侧栏品牌区沿用工程既有名 `echannel-agent` 与副标题「电子渠道 Agent 能力底座」，不改成设计稿里的「需求中枢」；顶栏左侧显示当前视图名，右侧仅保留页面级操作（修改密码、退出登录，以及仍归页面内的运维台刷新按钮）。
- 侧栏底部显示当前认证用户的 `displayName`（`auth/session.ts`），不引入设计与假控件；「用户管理」入口仅在 `isAdmin` 时渲染。
- 设计稿正文里的演示人名、数字、需求编号不入代码；页面文案以既有中文规格（`qa-conversation-copy` 等）为准。

## Risks / Trade-offs

- [`ChatPanel.vue` 与未提交改动 / `add-rdmp-user-auth` 重叠] → 实施顺序上把 AI 视图放最后（P6），全程不代为提交其他任务的未提交代码，也不覆盖其认证与用户管理代码；P6 前不对 ChatPanel 做任何编辑，接入整页视图时只做容器适配。
- [全局变量重映射引起既有页面颜色变化] → P0 完成后单独验证既有视图的对比度与可读性；每阶段独立验证，出问题可按阶段回退对应文件改动。
- [Element Plus 局部样式覆盖不彻底，出现新旧视觉混杂] → 接受局部差异，优先保证功能与可读性；每个页面阶段以截图走查确认后再进入下一阶段。
- [占位区块过多导致页面空洞] → 真实数据区块作为视觉主体，占位区块压缩为单行卡片；占位数量与文案集中在 PendingBlock 调用处，后续接上接口时可逐块替换。
- [画板为 1440×900 固定像素，与响应式实现存在偏差] → 以弹性布局还原层级与配色，不追求像素一致；窄屏（375px）以不横向溢出为准。

## Migration Plan

- 前置：确认 `chat-input-streamline` 已归档、`ChatPanel.vue` 的未提交改动保持原样；基于 `add-rdmp-user-auth` 的最终外壳（含登录、改密、用户管理）接入，不覆盖其未提交代码。
- 按 P0 → P6 分阶段推进，每个阶段可独立验证与被 revert：P0 样式底座（无行为变化）→ P1 外壳 + 工作台 → P2 需求管理 → P3 字典维护 → P4 流程视图 → P5 运维台 → P6 AI 助手整页化。不代为执行 git commit。
- 无数据迁移、无接口变更、无部署配置变更；回退即 revert 对应提交。
- 回归重点：登录/改密门禁、7 个视图的深链、`?view=` 回退、管理员用户管理入口、需求/字典写操作、流程只读、运维台只读降级、AI 对话流（P6 后）。

## Open Questions

- 是否把控制台品牌名改为「需求中枢」——不阻塞实现，默认保留 `echannel-agent`，如要改只需替换品牌区文案。
- 是否在 `src/assets/fonts` 本地打包 Geist / JetBrains Mono 子集（体积换字形）——P0 评估后决定，不影响规格与任务拆分。

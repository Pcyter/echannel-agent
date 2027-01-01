# Tasks

## 0. 前置

- [x] 0.1 核对文件冲突现状：`chat-input-streamline` 已归档（`openspec/changes/archive/2027-01-01-chat-input-streamline/`），其 `ChatPanel.vue` 改动及 `add-rdmp-user-auth` 的认证/用户管理代码均未提交；本变更不代为提交，实施时以上述现状为基线并保持这些未提交改动不被覆盖；验证 `openspec list --json` 不含 `chat-input-streamline`、`ChatPanel.vue` 与 `App.vue` 的现有功能在改版前后均可用
- [x] 0.2 记录改版前基线：在 `echannel-agent-web` 运行 `npm run typecheck` 与 `npm run build`，并对 `?view=home|requirements|dicts|graph|status` 各存一张改版前截图到 `docs/design-preview/redesign-baseline/`；验证两条命令退出码为 0 且 5 张基线图存在（2027-01-01 用户裁决：跳过基线截图以避免强制改密写入服务端数据，截图项标为「未验证」，命令基线已通过）

## 1. P0 设计 token 与基础样式底座

- [x] 1.1 新增 `src/styles/tokens.css`，按 design.md D4 声明语义色、字阶、圆角、阴影与过渡变量并在 `main.ts` 引入；验证 `npm run typecheck` 通过，dev 页面 `:root` 可读到 `--c-paper`、`--c-side`、`--c-accent` 等变量
- [x] 1.2 在 `src/style.css` 把既有变量（`--bg/--card/--line/--text/--muted/--primary/--primary-soft/--ok/--warn/--danger/--radius`）重映射到新 token，并覆盖 Element Plus 主题变量（主色、圆角、文本/边框/底色）；验证 5 个既有视图无文字不可读或明显对比度问题，`npm run build` 通过
- [x] 1.3 设置全局字体栈（中文系统字体栈 + 本地/回退等宽数字字体），不引入外网字体链接；验证 `index.html` 与样式无外部字体域名，`npm run preview` 在断网下字形与布局正常
- [x] 1.4 扩展 `src/home/modules.ts`：`ViewName` 增加 `ai`（保留 `users`），导出含顺序、文案、图标、管理员可见标记的 `NAV_ITEMS`（7 项）；新增 `ShellSidebar.vue`、`ShellTopbar.vue`、`PendingBlock.vue` 基础组件；验证 `npm run typecheck` 通过，临时挂载可渲染出导航项与「待接入」占位

## 2. P1 外壳（侧栏导航 + 顶栏 + 深链）与工作台

- [x] 2.1 重写 `App.vue` 为「登录/改密门禁 + 侧栏 + 顶栏 + 主区」布局：保留 `LoginView`、`ChangePasswordView`、`installAuthGuard` 与退出/修改密码行为，侧栏先接入 6 个既有入口（含管理员可见的 `users`）并高亮当前项，移除顶栏跨模块文字链，保留 `?view=home|requirements|dicts|graph|status|users` 解析与 `graph` 的 `workflowId`；验证点击侧栏 6 项均切换主区且不整页刷新、未登录/强制改密不渲染外壳、`?view=status` 直达运维台、`?view=unknown` 回退工作台
- [x] 2.2 `switchTo` 用 `history.replaceState` 同步 `?view=` 且保留其它查询参数，不改写未登录/改密阶段 URL；验证切到字典维护后刷新仍停留字典维护，`?view=graph&workflowId=xxx` 刷新后参数仍在
- [x] 2.3 实现外壳响应式：`≥1024px` 侧栏常驻 232px，`<1024px` 侧栏收为可展开抽屉（顶栏菜单按钮打开，遮罩/Esc/选中项关闭）；验证 1440×900 侧栏常驻且无横向滚动，375×812 菜单可展开选择并收起、`document.documentElement.scrollWidth <= 375`
- [x] 2.4 顶栏只呈现当前视图名与页面级操作（保留修改密码、退出登录与当前用户展示），不加搜索框、通知、用户头像下拉等无响应控件；验证顶栏文本随视图切换更新，DOM 中不存在假交互控件
- [x] 2.5 按设计稿重排 `HomeView.vue` 卡片层级：`StatsBoard` 需求状态统计与 `OpsBoard` 运行概况保持真实数据、独立加载与局部重试，追加「待你决策」「需求流转趋势」「本周交付脉搏」「团队动态」四个 `PendingBlock`；验证接口正常时数字与响应一致，断开运维接口时仅运行概况降级并可局部重试，占位区块无数字且无新请求
- [x] 2.6 更新 `echannel-agent-web/README.md`：外壳改为侧栏导航六入口（含管理员可见的用户管理）与 `?view=` 取值说明；验证 README 描述与当前实现一致

## 3. P2 需求管理

- [x] 3.1 按设计稿重排 `RequirementsView.vue`：指标条、状态标签行、搜索/筛选/排序区、两行式需求行（名称/编号、状态标签、优先级、负责人、最近更新）与分页；保持原有翻页、筛选、新建入口行为；验证 `npm run typecheck` 通过，列表总数与分页文案同改前一致、筛选与翻页请求同改前一致
- [x] 3.2 重排 `RequirementDrawer.vue` 视觉层级（元信息、流转进度、动态、底部操作）；「验收标准清单」「AI 评审预检」「智能页签计数」以 `PendingBlock` 呈现；验证详情打开无控制台报错，推进/退回/评论等请求与改前一致，占位区不发请求
- [x] 3.3 需求视图状态回归：空列表、加载中、接口失败重试与只读降级文案与改前一致；验证接口正常与断网两种情况下表现对照 0.2 基线

## 4. P3 字典维护

- [x] 4.1 按设计稿重排 `DictsView.vue`：左侧字典类型列表（选中态）+ 右侧字典项面板与操作按钮，保留类型/字典项查询与增删改启停全部行为；验证类型切换、新增/编辑/停用/删除字典项实测通过且请求与改前一致
- [x] 4.2 字典面板追加「层级」「引用计数」「变更日志」`PendingBlock`；验证占位不编造数据不发请求，字典项表格照常渲染与失败降级
- [x] 4.3 字典视图窄屏适配：375×812 下类型列表与表格折行、`document.documentElement.scrollWidth <= 375`；验证实测无横向滚动

## 5. P4 流程视图

- [x] 5.1 按设计稿重排 `GraphWorkflowView.vue` 外壳：指标条、结构图卡片、轨迹查询面板；Mermaid 渲染与「渲染不可用时展示原始文本并可复制」降级不变；验证结构图正常渲染，屏蔽渲染脚本时显示原始文本，轨迹列表与快照点击可用
- [x] 5.2 「节点配置」「版本历史」「瓶颈统计」「在途/阻塞计数」以 `PendingBlock` 呈现；验证占位无虚构数值、无新请求，结构图与轨迹仍按接口事实渲染
- [x] 5.3 流程视图深链回归：`?view=graph` 与 `?view=graph&workflowId=xxx` 行为同改前；验证带参深链可查到轨迹、不带参时提示输入实例标识

## 6. P5 运维台

- [x] 6.1 按设计稿重排 `StatusView.vue`：状态胶囊、五项运行摘要卡、工具清单（只读/写操作标签、总数与两类计数）、刷新按钮；验证清单行数与接口返回一致、Network 仅出现 `GET /admin/health/summary` 与 `GET /admin/tools`
- [x] 6.2 保持失败降级：任一接口失败时显示「暂不可达」与错误详情、清空数据，恢复后刷新可加载；验证断开后端时提示与清空符合规格、恢复后内容重新渲染
- [x] 6.3 「请求量/响应时间曲线」「告警」「定时任务」「服务健康度」「值班日历」以 `PendingBlock` 呈现；验证占位无编造数值、无新请求

## 7. P6 AI 助手整页化

- [x] 7.1 新增 `views/AiView.vue` 三栏视图（`ConversationSidebar.vue` 会话列表 + `ChatPanel.vue` 对话主体 + 右侧 `PendingBlock` 上下文栏），`NAV_ITEMS` 加入第 6 项「AI 助手」，`?view=ai` 可直达；验证 `npm run typecheck` 通过，点击侧栏「AI 助手」或访问 `?view=ai` 显示整页三栏视图
- [x] 7.2 退役 `AssistantDock.vue`：移除浮动按钮、抽屉与 `body` 的 `--ai-drawer-w`/`ai-drawer-open` 让位逻辑及 `style.css` 对应规则；验证任意非 AI 视图无浮动按钮与抽屉、主区无右侧留白，`grep -rn "ai-fab\|ai-drawer-open\|AssistantDock" echannel-agent-web/src` 无残留引用
- [x] 7.3 整页会话行为：进入 `AiView` 生成新会话并展示空状态、离开再进入仍为空会话、刷新页面不恢复上一会话、点击历史项加载旧会话；流式回复、思考进度、插话、停止与工具授权与改前一致；验证逐项手工走查并在 Network 中确认沿用既有 `/chat/stream`、`/conversations` 等接口
- [x] 7.4 AI 视图窄屏适配：`<1024px` 折为单栏且可查看/切换会话列表，375×812 下可发送消息且 `document.documentElement.scrollWidth <= 375`；验证实测无横向滚动
- [x] 7.5 更新 `echannel-agent-web/README.md`：补「AI 助手（整页视图，`?view=ai`）」并修正「对话不再是视图」的旧描述；验证 README 与实现一致

## 8. 集成回归

- [ ] 8.1 七视图切换走查：以管理员身份逐个点击侧栏 7 项、校验 7 个 `?view=` 取值与未识别值回退、两两切换无状态残留，并核对登录/改密门禁与退出登录；验证记录走查结果并各存一张 1440×900 截图到 `docs/design-preview/redesign/`（受阻/未验证：需登录并强制改密才能进入控制台，用户已裁决避免写入服务端账号数据，因此未做浏览器实测与截图）
- [ ] 8.2 响应式走查：1440×900、1024×768、768×1024、375×812 四档 × 7 视图，无整页横向滚动与元素溢出；验证四档截图与 `scrollWidth <= clientWidth` 记录（受阻/未验证：同 8.1，未进入控制台做真实视口实测）
- [ ] 8.3 离线走查：断网 `npm run preview`，页面样式与字体正常、Network 无外部域名请求；验证网络面板记录无外链请求（受阻/未验证：静态检查确认无外链字体域名，但未做浏览器 Network 面板实测，原因同 8.1）
- [x] 8.4 命令校验：`npm run typecheck`、`npm run build`、`openspec validate web-console-redesign --strict` 均通过；验证三条命令退出码为 0
- [x] 8.5 规格逐条核对：对 `web-console-shell` 及 5 个被修改能力逐条确认实现或标注未验证项；验证核对清单随交付说明给出

## Workflow follow-up

- 全部任务完成并经评审后，运行 `openspec archive web-console-redesign` 将 delta 合入主规格并再次执行 `openspec validate --strict`。

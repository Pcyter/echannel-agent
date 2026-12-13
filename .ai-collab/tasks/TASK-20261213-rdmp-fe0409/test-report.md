# 测试报告：TASK-20261213-rdmp-fe0409（RDMP 前端业务页面 FE-04~09）

- 执行人：Sol（后台 agent）
- 日期：2026-12-13
- 环境：Windows 10 + Git Bash；echannel-agent-web（Vue 3 + Element Plus，vite 6）
- 后端 8084 状态：**离线**（主会话未启动，且 rdmp 后端依赖本地 MySQL、target 无构建产物，Sol 位不越权启动后端栈）

## S7 typecheck — PASS

`npm run typecheck`（vue-tsc --noEmit）**零错误零输出**。过程中修复 2 处 TS18047（drawer 内 await 后 `detail.value` 可空，改为闭包捕获 `before` 后合并）。

## S1 需求看板 — PASS（代码级 + 离线运行时）

- 运行时（Playwright/chromium，8084 离线）：`npm run dev` 起服后页面 200；需求视图渲染出 **8 张统计卡片**（DRAFT/REVIEWING/SCHEDULED/DEVELOPING/ACCEPTED/REJECTED/CLOSED/CANCELLED，字典缺失回退 code——BR-14 生效）、过滤栏（项目/状态/优先级/类型/关键词 5 项）、el-table、分页器、新建按钮齐全；**离线告警条出现，页面不崩溃、零 pageerror**。
- 新建弹层可打开，8 个表单项齐全；提交按钮 loading+disabled 防重（代码级：`creating` 标志，提交前置灰）。
- 过滤/分页为代码级验证（后端离线无法回数据）：查询参数仅 projectId/status/priority/type/keyword/page/size（U06 白名单口径）。
- 详见脚本 `fe_offline_check.py`（结果 10/10 PASS）与截图 `shot-requirements-offline.png`、`shot-create-dialog.png`。

## S2 需求详情编辑 — 代码级 PASS

- 字段编辑（title/description/type/priority/owner/reviewer/expectDate，date-picker value-format=YYYY-MM-dd）带 `version` 提交（PUT 白名单字段）。
- 1005 分支：`ElMessage.error('数据已被他人修改，已刷新为最新内容')` + 自动 `loadDetail()`/`loadHistory()` 刷新；终态（CLOSED/CANCELLED）表单禁用（1007 前端面）。
- 后端离线，未能实测 1005 回包路径——**受限项**。

## S3 流转按钮 — 代码级 PASS

- 按钮组由 `TRANSITIONS[status]` 状态机映射（DRAFT:[submit_review,cancel] … CLOSED/CANCELLED:[]），空数组时显示"当前状态无可用动作"。
- approve/reject 仅当 `reviewer === currentUser()`（localStorage `rdmp.userId`，缺省 anonymous；需求视图头部可切换）时可见；1008 走 `errorText` 映射"仅审批人可执行"。
- 流转带 remark（≤512）与 version；1005 同 S2 处理。后端离线未实测回包——**受限项**。

## S4 评论与历史 — 代码级 PASS（结构）+ 离线渲染 PASS

- 评论正序（后端 U10a 时间正序）、发表后刷新评论与历史，作者经 X-User-Id 透传；发表按钮防重。
- 历史 el-timeline：action 图标区分（CREATE=Plus/UPDATE=Edit/TRANSITION=Right/COMMENT=ChatDotRound，来自 element-plus 依赖树 @element-plus/icons-vue，未改 package.json）+ timeline type 着色；UPDATE/TRANSITION 的 oldValue/newValue 按 field 经字典（type/priority/status）翻译，缺失回退 code。

## S5 项目管理页 — PASS（离线运行时 + 代码级）

- 运行时：页面渲染、离线告警、新建弹层打开。
- 编码规则 `^[A-Z0-9_-]{1,32}$` 前端校验实测：输入 `lower_case` 提交 → 表单错误提示出现（Playwright 实测 True）。
- 列表归档标签（status===0 → 已归档 tag）、归档 ElMessageBox 确认、归档后按钮禁用；详情弹层展示 8 状态计数（U03 statusCounts）。

## S6 字典管理页 — PASS（离线运行时 + 代码级）

- 类型 tab（/dicts/types）+ 项表格；code 列只读（编辑对话框 itemCode disabled，提示 BR-13）；label/sort/color/status/remark 可编辑，保存带 version（1005 时关弹层并刷新）。
- 删除经确认框；1009/1010 直接以 `ElMessage.error` 展示（errorText 映射 + 后端 message 兜底）。

## 转译/页面探测（dev server 在线期间，curl）

```
200 /                                200 /src/main.ts
200 /src/App.vue                     200 /src/api/rdmp.ts
200 /src/rdmp/store.ts               200 /src/views/RequirementsView.vue
200 /src/views/RequirementDrawer.vue 200 /src/views/ProjectsView.vue
200 /src/views/DictsView.vue         200 /src/views/GatewayView.vue
```

dev server 已停止（PID 19888 已 kill，复查 5173 不可达）。

## 受限说明（如实记录）

1. **8084 离线**：所有带后端数据回路的交互（列表数据、详情、流转、评论、历史、字典 CRUD、1005/1008/1009 错误路径）为**代码级自检**，未实测真实回包。建议主会话起 8084 后按 acceptance.feature 人工/自动复跑。
2. 无浏览器人工点检，运行时验证以 headless chromium 脚本代替（`fe_offline_check.py`、`fe_debug_net.py`）。
3. 页面在 8084 离线时告警条出现约需 2.5s（chromium 对 connection refused 的 fetch 完成延迟），非缺陷。
4. 控制台残留 3 条 500 为 StatusPanel 既有相对路径 `/api/v1/admin/*` 请求打到 vite（agent 后端离线），属 fe0103 前既有行为，本次未触碰。

## 验证脚本与产物

- `fe_offline_check.py` — 离线韧性全量检查（10/10 PASS）
- `fe_debug_net.py` — 网络归因调试脚本
- `shot-requirements-offline.png` / `shot-projects-offline.png` / `shot-dicts-offline.png` / `shot-create-dialog.png`

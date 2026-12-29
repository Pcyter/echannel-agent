# Proposal

## Why

`GET /api/v1/admin/health/summary` 与 `GET /api/v1/admin/tools` 仍在对外提供运行摘要与工具权限清单，但前端控制台在早前的视图收口后已无任何页面消费这两个接口——演示与排障时只能靠 `curl` 或日志确认「当前 profile / 模型通道 / 会话存储 / 注册了哪些工具 / 哪些是写操作」，接口成为没有使用方的悬空能力。本次把这两个只读接口接回控制台，用一页「运维台」把它们变成可核对的事实来源。

## What Changes

- 新增前端只读视图「运维台」（`echannel-agent-web/src/views/StatusView.vue`）：上行 5 张运行摘要卡（环境 / 模型通道 / 会话存储 / 注册工具数 / 默认分级），下行工具清单表（工具名、权限标签、超时、结果上限、用途与边界），表头上方给出「共 N 个、只读 x / 写操作 y」的汇总与「写操作默认拒绝」提示。
- 视图顶部提供「刷新」与最近刷新时间；接口失败时以提示条如实报「运维接口暂不可达」并给出错误详情，同时清空摘要与工具数据，**不展示任何占位或伪造值**。
- 控制台顶栏新增「运维台」入口（打开时隐藏自身），页面顶部约定由「品牌 + 至多两个文字按钮」修订为「至多三个文字按钮」，同 `add-graph-workflow-viewer` 修订约定时的留痕方式。
- 深链扩为 `?view=requirements|dicts|graph|status`。
- 该视图不含任何写操作、不推进流程、不修改任何服务端状态。
- **无接口契约变更**：两个 `admin` 端点的路径、字段、语义均不变；本次只增加使用方。
- **修正既有规格的视图枚举**：`rdmp-requirement-management` 中「前端不再提供项目管理入口」一条的场景仍写「其余视图（对话、状态、需求、字典）」，与当前控制台（需求 / 字典 / 流程 / 运维台，对话为浮动抽屉）不符，本次一并校正。

## Capabilities

### New Capabilities

- `ops-console-view`: 控制台「运维台」只读视图的行为契约——数据来源限于两个 admin 只读端点、字段一一映射、权限标签口径、失败即如实降级不造数、不产生任何写操作或流程推进。

### Modified Capabilities

- `rdmp-requirement-management`: 「前端不再提供项目管理入口」的场景中视图枚举由「对话、状态、需求、字典」更正为「需求、字典、流程、运维台」，其余约束不变。

## Impact

- 前端：新增 `src/views/StatusView.vue`；`src/App.vue`（视图枚举、顶栏入口、深链、文件头注释）；`echannel-agent-web/README.md` 与根 `README.md` 的视图/端口说明。
- 复用既有未使用的 `src/api/client.ts` 的 `summary()` / `tools()` 与 `src/types.ts` 的 `HealthSummary` / `ToolInfo`；不新增依赖、不引入路由库。
- 后端与接口：无改动；`AdminController` 的两个方法保持原样。
- 验证：`npm run build`（含 `vue-tsc --noEmit`）与浏览器实测（成功态 + 失败态）为验收手段。

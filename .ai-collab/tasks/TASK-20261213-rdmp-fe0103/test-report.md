# test-report：TASK-20261213-rdmp-fe0103（Sol 自检初稿）

- 环境：Windows 10 + Git Bash，node_modules 已存在
- 日期：2026-12-13

## 验证结果总览

| 场景 | 结果 | 说明 |
|---|---|---|
| S1 Element Plus 集成 | PASS | 见下 |
| S2 前缀路由与最长匹配 | PASS（代码级，无浏览器） | 见下 |
| S3 持久化与预置保护 | PASS（代码级，无浏览器） | 见下 |
| S4 健康探活 | PASS | 8084 在线态实测；离线态以 8081 实测 |
| S5 请求透传与解包 | PASS（后端契约实测 + 前端代码级） | 见下 |
| S6 顶栏三视图 | PASS（代码级，无浏览器） | 见下 |

## S1 Element Plus 集成

- `npm install element-plus` → `added 21 packages in 33s`，dependencies 新增 `element-plus ^2.x`
- `npm run typecheck`（vue-tsc --noEmit）→ **零错误零输出**
- 入口 `src/main.ts`：`app.use(ElementPlus)` + `import 'element-plus/dist/index.css'`（全量引入，未改 vite.config.ts）
- Vite dev 下 `GET /src/main.ts` 转译产物确认 element-plus 模块与样式被正确解析（HTTP 200）

## S2 前缀路由与最长匹配（代码级）

- `src/gateway/routes.ts` 的 `resolve()` 遍历路由表取**最长前缀**命中（精确匹配或 `前缀/` 开头）
- 预置 `/api/agent`→`http://localhost:8081`、`/api/rdmp`→`http://localhost:8084`
- `addRoute('/api/rdmp/api/v2', ...)` 支持更长前缀且 `resolve` 按长度优先命中（typecheck 通过；无浏览器未做 UI 实操）

## S3 持久化与预置保护（代码级）

- 整表写 localStorage，键 `rdmp.gateway.routes`；load 时预置路由以代码内为准（防删除/篡改后缺失），地址保留本地修改值；损坏 JSON 回退预置
- `removeRoute()` 对 `builtin===true` 返回错误"预置路由不可删除"；管理页删除按钮对预置置灰；`updateTarget()` 仅改地址

## S4 健康探活

- `src/gateway/health.ts`：30s `setInterval` 轮询各目标 `/actuator/health`（fetch，credentials omit），解析 `status` 字段，失败不重试
- 实测：`curl http://localhost:8084/actuator/health` → `{"groups":[...],"status":"UP"}`（在线态，管理页显示"在线 (UP)"）
- 实测：`curl http://localhost:8081/actuator/health` → 连接失败（curl 000）（离线态，管理页显示"上游离线，请求可能失败"，danger 红标）

## S5 请求透传与解包

- `src/api/http.ts`：经 `resolve()` 得目标绝对地址直连；注入 `X-Trace-Id`（有则透传，无则 UUID）与 `X-User-Id`（缺省 anonymous）；解包 `{code,message,data,traceId}`，code==0 返回 data，否则抛 `ApiError{code,message,traceId}`；网络不可达抛"上游离线，请求可能失败"
- 后端契约实测：`curl http://localhost:8084/api/v1/ping -H "X-Trace-Id: test-trace-123" -H "X-User-Id: anonymous"` → `{"code":0,"message":"ok","data":"pong","traceId":"test-trace-123"}`（traceId 回显，解包路径成立）

## S6 顶栏三视图

- `src/App.vue` 顶栏新增 对话 / 状态 / 网关管理（后者带"技术配置"角标）按钮组，默认 `chat`，条件渲染切换，未引入路由库
- ChatPanel / StatusPanel 组件本身零改动；状态视图复用 StatusPanel（v-if 切换避免双实例重复轮询）

## dev server 冒烟

- `npm run dev` → Vite v6.4.6 ready，`curl http://localhost:5173/` → **200**，HTML 正常返回
- `GET /src/main.ts`、`/src/views/GatewayView.vue`、`/src/api/http.ts` 转译均 200（无编译错误）
- 验证后已停掉 dev server（taskkill PID 20684）

## 受阻与说明

- 无浏览器环境，S2/S3/S6 的 UI 交互（点击新增/删除/切换）未实操，以上为代码级验证 + typecheck + Vite 转译级验证；建议人工或后续 Playwright 补浏览器级确认
- 其余步骤全部通过，无阻塞

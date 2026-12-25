# Design

## Context

动机见 `proposal.md`。以下只列约束事实，均来自当前代码与构建产物：

- `echannel-agent-graph` 已持有 `RequirementApprovalGraph`（Bean 在 `GraphWorkflowConfig`），流程为 `submit → analyze → approval_opinion → persist`，其中 `persist` 前设 `interruptBefore`；checkpoint 由 `FileSystemSaver` 落盘（可配 `memory`），`threadId` 即 `workflowId`。
- 已核实 `spring-ai-alibaba-graph-core:2.1.0.1` 提供 `CompiledGraph.getGraph(GraphRepresentation.Type, String)`，`Type` 仅 `PLANTUML` / `MERMAID`，`content()` 返回文本；`getStateHistory(RunnableConfig)` 返回 `Collection<StateSnapshot>`，`StateSnapshot` 提供 `next()` / `node()` / `state().data()`。后端**无需新增依赖**。
- 网关 `echannel-agent-gateway` 已有路由 `Path=/api/graph/**` → `http://localhost:8085`，`StripPrefix=2`。前端调用路径形如 `/api/graph/api/v1/workflows/...`，路由表无需改动。
- 前端 `src/api/http.ts` 的 `http()` **强制解包统一信封** `{code, message, data, traceId}` 并要求响应是 JSON；`text/plain` 会被判为「响应不是合法 JSON」。因此结构图内容必须放进 `data` 字段，不能用纯文本响应。
- 前端无 `vue-router`：`App.vue` 用 `activeView` 状态在 `requirements` / `dicts` 之间切换；`App.vue` 顶部注释记录了「顶栏只留品牌 + 一个文字按钮」的既有约定。
- 前端技术栈为 Vue 3.5 + Element Plus 2.14，`main.ts` 全量引入 Element Plus，未使用按需插件；`package.json` 目前不含任何图渲染依赖。

## Goals / Non-Goals

**Goals:**

- 在既有 graph 服务内暴露只读查看接口，复用现有 `CompiledGraph` 与 checkpoint，不引入新服务、新存储。
- 把查看能力做成控制台里的一个视图，非开发人员可直接使用，并支持用链接把某个流程实例发给别人。
- 渲染依赖失效时页面仍然可用（对应 spec 的降级要求）。

**Non-Goals:**

- 不做流程编辑、节点拖拽、运行时干预（不改 checkpoint、不触发恢复）。
- 不做实时推送或轮询刷新；页面上是「查询时点」的快照。
- 不接入 Spring AI Alibaba Studio（2.1.x 无对应发布版本）。
- 不改变 `graph-requirement-workflow` 的任何既有行为与接口契约。

## Decisions

### D1：接口放在 graph 模块，不新建调试服务

复用 `RequirementApprovalGraph` 的 `compiled()`，网关既有路由已通，运维面零新增。备选「独立 viewer 服务」会重复持有一份流程定义，容易与新流程定义漂移，否决。

### D2：接口契约沿用统一信封，结构图内容进 `data`

- `GET /api/v1/workflows/debug/diagram?type=mermaid|plantuml` → `data: {type, content}`
- `GET /api/v1/workflows/debug/trace/{workflowId}` → `data: [{node, next, state}]`

理由：`http()` 的解包契约是硬的，`text/plain` 直接不通。备选「返回 `text/plain` + 前端绕过 `http()` 专用 fetch」会让鉴权头、trace 透传、超时语义出现第二条路径，否决。

### D3：只读实现，绝不复用写路径

只调用 `getGraph` 与 `getStateHistory`；不调用 `invoke` / `updateState` / `withResume`。`ApprovalWorkflowService` 的写语义完全不动。这样「查看导致流程推进」在实现层就不可能发生，而不是靠约定。

### D4：不加 `@Profile("dev")`，改为只读 + 沿用既有身份口径

查看的对象是审批人与管理者，限定 dev 会让能力无法交付。风险由「只读 + 不做任何写入」控制，并沿用既有 `X-User-Id` / `X-Trace-Id` 透传；可见范围收紧留作后续独立变更（见 Open Questions）。备选「仅 dev 开放」与需求冲突，否决。

### D5：前端用三元视图 + 顶栏第二个文字按钮，并明确修订既有约定

`App.vue` 的 `ViewName` 扩为 `'requirements' | 'dicts' | 'graph'`，顶栏在「字典维护」旁增加「流程视图」按钮。这与 `App.vue` 注释里「顶栏只留一个文字按钮」的既有约定冲突，本次**明确修订为「品牌 + 至多两个文字按钮」**，并在该注释处同步更新，避免后续实施时被当作违规。

### D6：入口支持链接直达

流程视图接受 `?view=graph&workflowId=<id>` 形式的地址：页面加载时按 query 初始化视图与查询框。这样「增加查看按钮和链接」里的链接是可复制的深链，而不是另一个跳转入口。不引入 `vue-router`（会为一页付出整套路由改造）。

### D7：Mermaid 动态引入 + 文本降级

页面用动态 `import('mermaid')` 按需加载，渲染失败（含内网拉不到脚本）时展示原始文本 + 复制按钮，其余轨迹功能不受影响。备选「后端生成 PNG/SVG」需要 PlantUML jar 或 graphviz，给运维加负担，否决；备选「外链 mermaid.ink」在内网不可用，否决。

## Risks / Trade-offs

- **[私服可能未代理 mermaid]** → 实施前先确认 npm 源可拉取；即使拉不到，文本降级路径已满足 spec，不阻塞验收。
- **[查看接口暴露流程状态全文]** → 只读且无写入面；风险等级与现有需求查询接口同级。若需按角色收敛，另起变更加白名单，不在本次塞入。
- **[checkpoint 轨迹随推进变长]** → 接口返回全量历史，前端折叠展示；数据量异常时再考虑分页（当前流程最多 4 步，暂无必要）。
- **[`FileSystemSaver` 目录可能被清理]** → 空轨迹返回 `[]` 是 spec 明确契约，页面展示「无记录」而非报错。
- **[与前端的视图约定冲突]** → 已在 D5 显式修订并同步注释，避免留下自相矛盾的架构说明。
- **[查看端点与写入接口同前缀]** → 路径用 `/debug` 段区分意图，但**不依赖路径做鉴权**，避免给人「加了 debug 就安全」的错觉。

## Migration Plan

纯新增，无数据迁移。上线顺序：先发布 graph 模块（新接口）→ 再发布前端（入口按钮）。回滚：前端先撤入口，后端接口留着不影响任何既有调用；如需彻底回滚，删掉新增 Controller 与前端视图即可，无残留状态。

## Open Questions

- 查看权限是否需要收敛到「管理岗 / 审批人」，以及是否接入后续统一鉴权：不改变本次接口契约与页面结构，可在 apply 之后再定。

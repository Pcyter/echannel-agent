# Tasks

## 1. 后端只读查看能力

- [x] 1.1 在 `echannel-agent-graph` 新增只读查询类（如 `workflow` 包下 `GraphViewQuery`），封装「按类型取结构图文本」与「按 workflowId 取检查点轨迹」两项能力，轨迹项含 `node` / `next` / `state`；验证：新增单元测试，断言 Mermaid 文本包含 `submit`、`analyze`、`approval_opinion`、`persist` 四个节点名与两条条件出口标签，PlantUML 文本以 `@startuml` 开头、以 `@enduml` 结尾
- [x] 1.2 新增只读 Controller 暴露 `GET /api/v1/workflows/debug/diagram` 与 `GET /api/v1/workflows/debug/trace/{workflowId}`，按统一信封 `{code, message, data, traceId}` 返回，结构图内容放在 `data.type` / `data.content`；验证：参照 `RequirementWorkflowControllerTest` 的写法新增 MockMvc 测试，断言响应为 JSON、`code=0`、`data.content` 非空，且 trace 返回数组
- [x] 1.3 实现空轨迹与失败降级：未知 `workflowId` 返回 `code=0` 与 `data=[]`；结构图生成或轨迹读取异常时返回可读中文消息与 request 透传的 `traceId`；验证：测试分别断言未知实例返回空数组、异常分支消息中不含 `Exception` 字样与类全名
- [x] 1.4 补只读性回归测试：对同一 workflowId 连续调用 trace 两次，断言两次返回的 `node` / `next` 序列一致，且调用前后 `stateOf` 的 `next` 不变；验证：该测试通过，证明查看不推进流程

## 2. 前端流程视图

- [x] 2.1 确认 npm 源可拉取 `mermaid` 并加入 `package.json` 依赖；验证：`npm install` 成功，且 `npm run typecheck` 仍通过；若私服未代理该包，记录结论并只保留文本降级路径，不擅自更换渲染方案
- [x] 2.2 新增 `src/api/graph.ts`，定义 `GraphDiagram` / `GraphTraceStep` 类型与两个查询函数，统一走 `httpGet` 并沿用 `userOptions()` 的身份口径；验证：`npm run typecheck` 通过，且函数路径为 `/api/graph/api/v1/workflows/debug/...`
- [x] 2.3 新增 `src/views/GraphWorkflowView.vue`：左侧渲染流程结构图（动态 import mermaid），右侧按 workflowId 查询并展示轨迹时间线，点击某步展示该步状态 JSON；验证：本地同时启动 graph 模块与 `npm run dev`，输入一个已中断的 workflowId，页面出现 4 步轨迹且点击某步能看到 `approvalOpinion` 字段
- [x] 2.4 实现渲染不可用降级：mermaid 加载失败时展示可复制的原始文本与提示文案，轨迹查询保持可用；验证：临时把动态 import 地址改为不可达路径，页面不白屏、能复制文本，恢复后正常渲染
- [x] 2.5 为上述页面补充使用说明到 `echannel-agent-web/README.md`（入口、支持的地址参数、降级表现）；验证：按 README 步骤从零启动能复现页面

## 3. 控制台入口与深链

- [x] 3.1 修改 `App.vue`：`ViewName` 扩展为 `'requirements' | 'dicts' | 'graph'`，顶栏在「字典维护」旁增加「流程视图」按钮，并同步更新文件头注释里「顶栏只留一个文字按钮」的约定为「品牌 + 至多两个文字按钮」；验证：三个视图可互相切换，需求与字典的既有交互无回归
- [x] 3.2 支持深链 `?view=graph&workflowId=<id>`：页面加载时按 query 初始化视图并自动查询；页面内提供「复制链接」按钮；验证：直接打开带参地址能进入流程视图并自动出轨迹，复制出的链接在新标签页打开结果一致

## 4. 集成验证

- [x] 4.1 验证网关链路：经 `:8080` 访问 `/api/graph/api/v1/workflows/debug/diagram?type=mermaid` 与 `/trace/{id}`，确认前缀剥离、信封解包、`X-Trace-Id` 透传均正常；验证：curl 两条命令返回 `code=0`，且返回体中的 `traceId` 与请求头一致
- [x] 4.2 端到端验收：提交一条完整需求 → 在流程视图看到提交、分析、审批意见生成三步并停在中断点 → 提交审批决策 → 轨迹增至落库一步且状态为已落库；验证：按步骤执行并留存页面截图与两次 trace 响应
- [x] 4.3 更新 `docs/ARCHITECTURE.md`：记录两个只读端点、前端流程视图与顶栏约定的修订；验证：文档中出现端点清单、视图说明与约定修订条目，且与实际路由一致

## Workflow follow-up

- 变更评审通过后执行 `openspec archive add-graph-workflow-viewer`，归档前确认主规格 `graph-workflow-viewer` 已生成且 `openspec validate --strict` 通过。
- 归档后核对 `openspec/specs/graph-workflow-viewer/spec.md` 的 Purpose 与本次实现一致。

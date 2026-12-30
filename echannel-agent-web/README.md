# echannel-agent-web

前端控制台（Vue 3 + Vite + TypeScript）。

## 开发

```bash
npm install
npm run dev
```

默认 `http://localhost:5173`，`/api` 代理到 Python 后端网关 `http://localhost:9080`（前缀剥离与转发由网关负责）。如前后端分域部署，可设置 `VITE_GATEWAY_URL=http://localhost:9080` 直连网关。

## 对话流式输出

AI 助手对话经 `/api/agent/api/v1/chat/stream` 消费 SSE：先实时展示阶段进展，再按 `answer` 增量帧逐段输出正文，最终 `result` 帧落地置信度、证据、用量等元信息并收起思考过程。若设置 `VITE_AGUI_ENABLED=true`，则改走 `/api/runtime/agui`，按 `TEXT_MESSAGE_CONTENT` 多帧增量渲染。断流或超时时保留已输出正文并展示可读错误与追踪号，用户可按同一任务标识手动重试。

## 构建

```bash
npm run typecheck
npm run build
```

产物在 `dist/`，可直接由 Nginx 托管，反向代理 `/api` 到后端。

## 页面

四个视图，顶栏在任一时刻只显示另外三个入口：

- **需求管理**（默认）：需求列表、提交、审批决策
- **字典维护**：字典类型与字典项管理
- **流程视图**：需求审批工作流的只读查看（结构图 + 执行轨迹）
- **运维台**：只读运行摘要（环境/模型通道/会话存储/工具数/默认分级）与工具清单（权限/超时/结果上限/用途），数据来自 `/api/v1/admin/health/summary` 与 `/api/v1/admin/tools`；页面不含任何写操作或流程推进

深链：`?view=requirements|dicts|graph|status` 可直接打开对应视图（`graph` 另支持 `workflowId`，见下）。

## 流程视图

入口：顶栏「流程视图」按钮，或直接打开深链：

```
http://localhost:5173/?view=graph&workflowId=<流程实例标识>
```

- 左侧是流程结构图，可在 Mermaid / PlantUML 之间切换，并「复制源码」到编辑器里出图。
- 右侧输入 `workflowId`（即流程实例标识）后查询执行轨迹，点击某一步查看该步的完整状态快照；「复制链接」生成可发给别人的深链。
- 数据来自后端只读接口 `/api/graph/api/v1/workflows/debug/{diagram|trace}`，页面不提供任何推进或修改流程的操作。
- **降级行为**：结构图渲染器（Mermaid）是动态加载的独立分包。内网环境拉不到该分包时，左侧会提示渲染不可用并展示可复制的原始文本，右侧轨迹查询仍可正常使用。

## 说明

- 请求头自动带 `X-Trace-Id` 与 `X-User-Id`，便于与后端审计对齐。
- JSON 统一按 UTF-8 解码。
- 需求的新建与既有评审经 Graph 工作流中断确认后写入，对应接口为 `/api/graph/api/v1/workflows/requirements`。

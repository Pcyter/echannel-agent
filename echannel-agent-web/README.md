# echannel-agent-web

前端控制台（Vue 3 + Vite + TypeScript）。

## 开发

```bash
npm install
npm run dev
```

默认 `http://localhost:5173`，`/api` 代理到后端 `http://localhost:8081`。

## 构建

```bash
npm run typecheck
npm run build
```

产物在 `dist/`，可直接由 Nginx 托管，反向代理 `/api` 到后端。

## 页面

- 左：对话区，展示回答、置信度、降级提示、证据列表
- 右：运行状态、工具清单与权限、待审批事项（可通过/拒绝）

## 说明

- 请求头自动带 `X-Trace-Id` 与 `X-User-Id`，便于与后端审计对齐。
- JSON 统一按 UTF-8 解码。
- 待审批操作调用 `/api/v1/admin/approvals/{id}/decide`。

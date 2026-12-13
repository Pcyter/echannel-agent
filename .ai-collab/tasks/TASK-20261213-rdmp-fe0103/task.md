# 任务卡：RDMP 前端底座 FE-01~03（网关 + Element Plus + API 层）

| 字段 | 值 |
|---|---|
| task_id | TASK-20261213-rdmp-fe0103 |
| 日期 | 2026-12-13 |
| 负责人（Opus） | Claude（Opus 位）；实现由后台 agent 承担（Sol 位） |
| 档位 | L |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | 开发计划 FE-01/02/03；功能矩阵 G01-G05；决策记录 11 号 Q1/Q2 |
| 关联任务 | 与后端 BE-03/04/05 并行（目录无交集） |

## 目标与边界

**要解决什么：** echannel-agent-web 引入 Element Plus（Q1 放行）；实现前端网关（前缀路由 /api/agent→8081、/api/rdmp→8084，最长前缀匹配，localStorage 持久化，预置仅可改地址，30s 探活）；网关管理页；顶栏三视图切换（对话/网关标注"技术配置"）；统一 API 层（X-Trace-Id/X-User-Id 透传 + 响应解包）。

**不做什么（明确排除）：**
- 任何 RDMP 业务页面（FE-04+ 范围）
- ChatPanel / StatusPanel 现有功能不动（页面研发注意事项 #2）
- vite.config.ts / tsconfig.json 不改（治理红线）：网关直连后端绝对地址，依赖后端 CORS（8084 已配置）

## 验收口径摘要

引用 `acceptance.feature` S1-S6。

## allowed_paths（Sol 只改这些）

```
echannel-agent-web/src/**/*
echannel-agent-web/index.html
echannel-agent-web/package.json
echannel-agent-web/package-lock.json
echannel-agent-web/README.md
.ai-collab/tasks/TASK-20261213-rdmp-fe0103/**
```

## 分工与授标

| 角色 | 交付输入 | 回收产物 | 状态 |
|---|---|---|---|
| Sol（后台 agent） | 本任务卡 + api-contract.md | 代码 + 自检摘要（不 git commit） | 进行中 |
| Terra | acceptance.feature | test-report.md（agent 填初稿） | 进行中 |
| Luna | — | — | ~~未启用~~ |

## 决策日志（WARN / 打回 / 例外都记这里）

| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-13 | 判档 L | 跨多文件新功能 | Opus |
| 2026-12-13 | package.json/lock 加 deny 例外 | Q1 已裁决放行 EP（决策记录 11 号） | 用户（Q1）/Opus |
| 2026-12-13 | 网关直连后端绝对地址 + CORS，不改 vite 代理 | vite.config.ts 属治理红线；8084 已配 CORS（BE-01 Q2 兜底） | Opus |
| 2026-12-13 | 实现交后台 agent 串行完成，agent 不做 git 提交 | 避免与主会话抢 git 状态；完成后由 Opus 复核提交 | Opus |

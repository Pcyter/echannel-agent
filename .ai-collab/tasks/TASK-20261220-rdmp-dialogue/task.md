# 任务卡：RDMP 对话式需求管理（接口抽取 / 对话实现 / 对话查询分析）

| 字段 | 值 |
|---|---|
| task_id | TASK-20261220-rdmp-dialogue |
| 日期 | 2026-12-20 |
| 负责人（Opus） | 小庞（Opus 位） |
| 档位 | L |
| 类型 | 新增（跨模块：tools + app + 文档） |
| 状态 | 已放行 |
| 关联需求 | 用户三项任务：①抽取需求新增/审批/查询接口 ②对话模式实现新增/审批/查询 ③调用对话查询需求并分析 |
| 关联任务 | 依赖 BE-04/05/06（接口已放行）；不改动 rdmp 既有契约 |

## 目标与边界

**要解决什么：**
- 任务1：从既有 RDMP 代码抽取「新增 / 审批 / 查询」三类接口的端点、字段、口径、错误码，形成可执行契约（见 `api-contract.md` 与 docs 抽取文档）。
- 任务2：在 agent 侧新增三个 `AgentTool`（`rdmp_requirement_create` / `rdmp_requirement_approve` / `rdmp_requirement_query`），经 HTTP 调用 RDMP（编译零依赖，与 FRD 定位一致）；新增意图路由运行时，让用户通过 `POST /api/v1/chat` 的自然语言即可完成三类操作。
- 任务3：本地起 rdmp + app，实际调用对话完成一次「查询需求」，采集真实响应并分析（数量/状态/优先级分布、证据链、降级路径）。

**不做什么（明确排除）：**
- 不改 RDMP 既有接口、状态机、数据表（只读复用）
- 不做前端页面改动、不做真实鉴权（演示环境 X-User-Id 软约束口径不变）
- 不引入新的模型 function-calling 框架；意图解析用可测试的确定性规则（local/mock 可跑）

## 三项任务的流水线映射

| 用户任务 | ai-colab 阶段 | 产物 |
|---|---|---|
| 任务1 抽取接口 | 阶段0 需求契约化（Opus） | `api-contract.md` + `docs/rdmp-deliverables/13.对话式需求管理接口抽取.md` |
| 任务2 对话实现 | 阶段1 实现（Sol）+ 阶段2 验收（Terra） | Java 工具/运行时/单测 + `test-report.md` |
| 任务3 对话查询分析 | 阶段2 验收取证 + 阶段3 终审 | 对话真实响应 + 分析段落 + `trace.json` |

## 验收口径摘要

引用 `acceptance.feature` S1-S9。

## allowed_paths（Sol 只改这些）

```
echannel-agent-app/src/main/java/com/nxch/agent/app/rdmp/**/*
echannel-agent-app/src/main/java/com/nxch/agent/app/config/RdmpProperties.java
echannel-agent-app/src/main/resources/application.yml
echannel-agent-app/src/test/java/com/nxch/agent/app/rdmp/**/*
echannel-agent-app/src/test/java/com/nxch/agent/AgentApplicationTests.java
echannel-agent-app/src/main/java/com/nxch/agent/app/web/ChatController.java
docs/rdmp-deliverables/13.对话式需求管理接口抽取.md
.ai-collab/tasks/TASK-20261220-rdmp-dialogue/**/*
```

## 分工与授标

| 角色 | 交付输入 | 回收产物 | 状态 |
|---|---|---|---|
| Sol | 本任务卡 + api-contract.md | commit + 自检摘要 | 进行中 |
| Terra | acceptance.feature | test-report.md | 进行中 |
| Luna | — | — | ~~未启用~~ |

## 决策日志（WARN / 打回 / 例外都记这里）

| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-20 | 判档 L | 跨 app/tools 两模块新增工具 + 运行时 + 真机联调 | Opus |
| 2026-12-20 | 三项用户任务合并一卡 | 任务1/2/3 是同一能力的「契约→实现→验证」连续阶段，拆卡割裂追溯链 | Opus |
| 2026-12-20 | app 侧 HTTP 调用 rdmp，不编译依赖 rdmp | FRD 定位「与智能对话编译零依赖」；仅运行时 HTTP，复用 8084 既有接口 | Opus |
| 2026-12-20 | 意图解析用确定性规则而非模型 function-calling | local/mock 通道确定性可测；真模型通道可作为后续替代，不在本期范围 | Opus |
| 2026-12-20 | 写操作(create/approve)默认需 allowedTools 显式授权 | AgentRequest 口径：allowedTools 为空仅允许 READ_ONLY；query 默认放行 | Opus |
| 2026-12-20 | reporter/X-User-Id 由 ToolContext 透传，不收请求体 | 与 B01 BR-08 一致，防伪造提出人 | Opus |
| 2026-12-20 | WARN：8 个文件不在本任务 allowed_paths | 均为用户开工前既存改动（README/docs 1,9/FRD/scripts/.gitignore），本任务未触碰，属正常存量 | Opus（确认放行） |
| 2026-12-20 | WARN：3 个截图为 JSON 证据占位 | 项目 roles.luna=false，无 UI 走查；用真实响应 JSON 取证，比截图更可复核 | Opus（确认放行） |
| 2026-12-20 | WARN：commit 未回填 | 本任务产物未提交（用户未要求 commit）；提交后回填 trace.json | Opus（确认放行） |
| 2026-12-20 | 提交入库并回填 commit | feat(app) 1cbd41b（三工具 + 意图路由 + UAT 报告，34 文件）；commit 号已回填 trace.json | Opus（执行） |

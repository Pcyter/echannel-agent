# 任务卡：RDMP BE-08 评论模块（U10/D01-D02）

| 字段 | 值 |
|---|---|
| task_id | TASK-20261213-rdmp-be08 |
| 日期 | 2026-12-13 |
| 负责人（Opus） | Claude（Opus 位） |
| 档位 | M |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | 开发计划 BE-08；技术设计 §4.1 U10；功能矩阵 D01/D02 |
| 关联任务 | 依赖 be06（已放行） |

## 目标与边界

**要解决什么：** 发表评论（≤2000 必填、作者=X-User-Id、写 COMMENT 历史）与评论列表（时间正序）；归档项目/终态需求均可评论。

**不做什么（明确排除）：** 删除评论（D03，P2）。

## 验收口径摘要

引用 `acceptance.feature` S1-S5。

## allowed_paths（Sol 只改这些）

```
echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/**/*
.ai-collab/tasks/TASK-20261213-rdmp-be08/**
```

## 分工与授标

| 角色 | 交付输入 | 回收产物 | 状态 |
|---|---|---|---|
| Sol | 本任务卡 | commit + 自检摘要 | 进行中 |
| Terra | acceptance.feature | test-report.md | 进行中 |
| Luna | — | — | ~~未启用~~ |

## 决策日志（WARN / 打回 / 例外都记这里）

| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-13 | 判档 M | 实体/服务/控制器 3-4 文件 | Opus |
| 2026-12-13 | 评论与 COMMENT 历史同事务 | 对齐 C03 原子性口径 | Opus |

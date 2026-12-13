# 任务卡：RDMP BE-09 历史查询（U11/E02）

| 字段 | 值 |
|---|---|
| task_id | TASK-20261213-rdmp-be09 |
| 日期 | 2026-12-13 |
| 负责人（Opus） | Claude（Opus 位） |
| 档位 | M |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | 开发计划 BE-09；技术设计 §4.1 U11；功能矩阵 E02 |
| 关联任务 | 依赖 be08（已放行） |

## 目标与边界
**要解决什么：** GET /{id}/history——四类动作（CREATE/UPDATE/TRANSITION/COMMENT）按时间倒序；需求逻辑删除后历史仍可查（物理保留）。
**不做什么：** 历史分页（本期量级不需要）；前端时间线渲染（FE-07）。

## allowed_paths
```
echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/**/*
.ai-collab/tasks/TASK-20261213-rdmp-be09/**
```

## 决策日志
| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-13 | 判档 M | 单接口只读 | Opus |
| 2026-12-13 | 倒序排序 created_at DESC, id DESC | E02 口径，id 兜底同毫秒并列 | Opus |

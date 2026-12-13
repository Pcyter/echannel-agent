# 任务卡：RDMP BE-10 状态统计（U12/F01）

| 字段 | 值 |
|---|---|
| task_id | TASK-20261213-rdmp-be10 |
| 日期 | 2026-12-13 |
| 负责人（Opus） | Claude（Opus 位） |
| 档位 | M |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | 开发计划 BE-10；技术设计 §4.1 U12；功能矩阵 F01 |
| 关联任务 | 依赖 be06（已放行） |

## 目标与边界
**要解决什么：** GET /api/v1/requirements/stats?projectId=——按项目（缺省全局）返回各状态需求数 Map，8 状态含 0 值；与项目详情统计（U03）同口径。
**不做什么：** 优先级分布（F02，P2）。

## allowed_paths
```
echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/**/*
.ai-collab/tasks/TASK-20261213-rdmp-be10/**
```

## 决策日志
| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-13 | 判档 M | 单只读接口 | Opus |
| 2026-12-13 | 与 U03 复用同一 Service 方法 | 需求梳理 §5.3"复用同一查询逻辑" | Opus |

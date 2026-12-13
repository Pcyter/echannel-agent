# 任务卡：RDMP BE-12 单测与联调支撑

| 字段 | 值 |
|---|---|
| task_id | TASK-20261213-rdmp-be12 |
| 日期 | 2026-12-13 |
| 负责人（Opus） | Claude（Opus 位） |
| 档位 | M |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | 开发计划 BE-12；52 条 SIT 用例由 W8 联调执行（本卡提供可复跑的冒烟脚本） |
| 关联任务 | 依赖 be01-be11（已放行） |

## 目标与边界
**要解决什么：** 纯单测（状态机/响应包装/Trace）+ standalone MockMvc 控制器测试（无 Boot 4 AutoConfigureMockMvc，见环境坑）+ e2e 冒烟脚本（申请→审批→归档主链 + 评论 + 历史 + 统计 + 字典，可反复执行）。
**不做什么（明确排除）：** DB 依赖的集成测试（H2 口径与 MySQL DDL 漂移，得不偿失；真库验证由冒烟脚本承担）；52 条 SIT 用例自动化（W8 人工/半自动执行）。

## allowed_paths
```
echannel-agent-rdmp/src/test/**/*
scripts/**/*
.ai-collab/tasks/TASK-20261213-rdmp-be12/**
```

## 决策日志
| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-13 | 判档 M | 测试与脚本 | Opus |
| 2026-12-13 | 不引 H2 做集成测试 | DDL 含 MySQL 特有（LAST_INSERT_ID/DATETIME(3)），H2 模拟漂移风险大于收益；真库冒烟已覆盖 | Opus |
| 2026-12-13 | MockMvc 用 standaloneSetup | Boot 4 starter-test 无 @AutoConfigureMockMvc（环境坑记录） | Opus |

# 任务卡：RDMP BE-11 字典模块（O01-O05/H01-H05）

| 字段 | 值 |
|---|---|
| task_id | TASK-20261213-rdmp-be11 |
| 日期 | 2026-12-13 |
| 负责人（Opus） | Claude（Opus 位） |
| 档位 | L |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | 开发计划 BE-11；技术设计 §4.2 O01-O05、§5.4；功能矩阵 H01-H05 |
| 关联任务 | 依赖 be02（已放行） |

## 目标与边界
**要解决什么：** 字典类型列表（启用、id 序）、字典项查询（启用、sort 升序）、新增（code 唯一 1010、200 上限 1006）、编辑（label/sort/color/status/remark，code 不可改，乐观锁 1005）、删除（被引用 1009，T5 扫业务表+历史表）。
**不做什么（明确排除）：** 字典类型 CRUD（需求只有类型列表 H01）；字典管理页（FE-09）；AUDIT（Q6 不接）。

## allowed_paths
```
echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/**/*
scripts/mysql/**/*
.ai-collab/tasks/TASK-20261213-rdmp-be11/**
```

## 决策日志（WARN / 打回 / 例外都记这里）
| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-13 | 判档 L | 实体×2+服务+控制器+DDL 变更 | Opus |
| 2026-12-13 | WARN：§3.2 字典项表漏 version 列与 H04 乐观锁矛盾 | 补列（01 修正 + 03 增量脚本），以 H04 需求为准 | Opus |
| 2026-12-13 | 引用扫描范围：REQ_TYPE/REQ_PRIORITY→requirement.type/priority + history(field 对应 old/new)；REQ_STATUS_LABEL→requirement.status + history(field='status')；PROJECT_STATUS→project.status | T5"扫业务表与历史表" | Opus |
| 2026-12-13 | 200 上限按类型全量计数（含停用项） | Q4 裁决"保留，防枚举失控" | Opus |
| 2026-12-13 | 删除为物理删除（表无 deleted 列，§3.2） | 设计口径；被引用已由 1009 拦截 | Opus |

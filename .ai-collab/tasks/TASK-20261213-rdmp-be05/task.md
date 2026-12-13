# 任务卡：RDMP BE-05 需求编辑/分页/详情（U06-U08）

| 字段 | 值 |
|---|---|
| task_id | TASK-20261213-rdmp-be05 |
| 日期 | 2026-12-13 |
| 负责人（Opus） | Claude（Opus 位） |
| 档位 | L |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | 开发计划 BE-05；技术设计 §4.1 U06-U08、§5.3；功能矩阵 B02-B04 |
| 关联任务 | 依赖 be04（已放行）；被 BE-06/08/09 依赖 |

## 目标与边界

**要解决什么：** 编辑（字段级 diff 历史 + 乐观锁 1005 + 终态禁编辑 1007）、分页过滤查询（size≤100、id 倒序）、详情（含字典 label/color 翻译 + version）。

**不做什么（明确排除）：**
- 流转（BE-06）；字典管理接口（BE-11，本卡只读翻译）
- B05 删除需求（P2）

## 验收口径摘要

引用 `acceptance.feature` S1-S7。

## allowed_paths（Sol 只改这些）

```
echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/**/*
.ai-collab/tasks/TASK-20261213-rdmp-be05/**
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
| 2026-12-13 | 判档 L | 多文件新功能 | Opus |
| 2026-12-13 | 乐观锁用 flex UpdateEntity（实体+version 条件），0 行→1005 | §5.3 步骤 5 口径 | Opus |
| 2026-12-13 | diff 字段白名单：title/description/type/priority/owner/reviewer/expectDate | reporter 不可改（BR-08）；status 只走流转 | Opus |
| 2026-12-13 | 枚举字段 diff 存 item_code（type/priority），翻译在读取侧 | BR-14 | Opus |
| 2026-12-13 | 详情返回嵌套 typeLabel/typeColor 等，B04 口径"code+label+color" | 功能矩阵 B04 | Opus |

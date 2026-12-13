# 任务卡：RDMP BE-04 需求创建与当日编号（U05/B01）

| 字段 | 值 |
|---|---|
| task_id | TASK-20261213-rdmp-be04 |
| 日期 | 2026-12-13 |
| 负责人（Opus） | Claude（Opus 位） |
| 档位 | L |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | 开发计划 BE-04；技术设计 §5.2 编号生成 / §4.1 U05；功能矩阵 B01 |
| 关联任务 | 依赖 be03（已放行）；被 BE-05/06 依赖 |

## 目标与边界

**要解决什么：** 创建需求接口——项目启用校验（1003）、字典 code 校验、`REQ-YYYYMMDD-XXXX` 当日自增编号（Asia/Shanghai）、初始 DRAFT、同事务写 CREATE 历史。

**不做什么（明确排除）：**
- 需求编辑/分页/详情（BE-05）
- 流转与乐观锁（BE-06）
- 跨天重置的真机时间穿越验证（以序列表主键=日期隔离逻辑保证，见验收 S8 说明）

## 验收口径摘要

引用 `acceptance.feature` S1-S8。

## allowed_paths（Sol 只改这些）

```
echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/**/*
echannel-agent-rdmp/src/test/**/*
.ai-collab/tasks/TASK-20261213-rdmp-be04/**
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
| 2026-12-13 | 判档 L | 7+ 文件新功能 | Opus |
| 2026-12-13 | 取号用 JdbcTemplate 裸 SQL（LAST_INSERT_ID 原子取号），不用 flex 实体 | §5.2 明确原子 SQL 口径；flex 无直接等价物 | Opus |
| 2026-12-13 | reporter 取 X-User-Id（BR-08 操作人口径），不开放请求体覆盖 | 防伪造提出人；B01 选填字段不含 reporter | Opus |
| 2026-12-13 | uk_req_code 冲突重试 ≤3 次后抛 500 | BR-11 跳号可接受；无限重试掩盖故障 | Opus |
| 2026-12-13 | CREATE 历史只记 action+operator，不记字段 | E01 字段级 diff 从 UPDATE 才开始（B02） | Opus |

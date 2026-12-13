# 验收报告：TASK-20261213-rdmp-be11

> Terra 位 · 2026-12-13 · rdmpdb

| 场景 | 结果 | 证据 |
|---|---|---|
| S1 类型列表 | ✅ | [REQ_TYPE, REQ_PRIORITY, REQ_STATUS_LABEL, PROJECT_STATUS] 按 id 序 |
| S2 项查询排序 | ✅ | FEATURE(1)→OPTIMIZATION(2)→DEFECT(3)→TECH(4) sort 升序 |
| S3 新增与唯一 | ✅ | PERF 创建 code=0 version=1；同 code 重复 1010 |
| S4 编辑与乐观锁 | ✅ | label→perf-v2 version=2；旧 version 1005；请求体无 itemCode（code 结构性不可改） |
| S5 引用禁删 | ✅ | 需求 type=DEFECT 时删 DEFECT → 1009；无引用 PERF 删除 code=0 |
| S6 历史引用禁删 | ✅ | 历史 field=priority old_value=P3 → 删 P3 1009 |
| S7 类型不存在 | ✅ | GET/POST 均 1001 |

## 过程修复（记决策日志）
1. §3.2 字典项表漏 version 列与 H04 矛盾 → 01_schema 修正 + 03 增量脚本，已对本地库执行
2. flex 实体 NOT NULL 默认列显式 NULL 坑（version/created_at）→ 创建时置 version=1、时间戳 onInsertValue

**7/7 通过，BE-11 验收通过。**

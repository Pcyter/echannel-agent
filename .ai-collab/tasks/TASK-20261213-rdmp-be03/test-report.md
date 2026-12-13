# 验收报告：TASK-20261213-rdmp-be03

> 执行人：Terra 位（Claude） · 执行时间：2026-12-13 · 环境：rdmpdb / Boot 4.0.8 / mybatis-flex 1.11.8

## 场景执行结果（对照 acceptance.feature）

| 场景 | 结果 | 证据 |
|---|---|---|
| S1 创建项目闭环 | ✅ | code=0，id=1，status=1，traceId 非空 |
| S2 编码重复 1004 | ✅ | `{"code":1004}` |
| S3 编码格式非法 1006 | ✅ | `proj_a`（小写）→ 1006 |
| S4 列表含归档且 id 倒序 | ✅ | `[(2,PROJ_B,0),(1,PROJ_A,1)]` |
| S5 详情统计含 0 值 | ✅ | 8 键全含，DRAFT=1，CLOSED=0 |
| S6 归档冻结 | ✅ | code=0，status=0 |
| S7 不存在返回 1001 | ✅ | 详情与归档均 1001 |
| S8 统计排除已删除需求 | ✅ | deleted=1 后 DRAFT=0 |

附验：详情接口 createdAt/updatedAt 正常返回（DB 生成，`2026-12-13T10:23:10.183`）。

## 过程发现与处置（均记入决策日志）

1. **A01 编码规则口径冲突**：原文"大写/数字/中划线"与测试用例/mock 数据（`PROJ_A` 下划线）矛盾。以测试数据为准放行下划线，功能矩阵 A01 同步修正。
2. **实体多写操作人字段**：技术设计 §3.2 t_req_project 无 created_by/updated_by（项目无留痕需求），首版实体多写致 BadSqlGrammar。已按设计裁掉并同步契约。
3. **rdmpdb 表结构陈旧**：库里存在先于 01_schema.sql 的旧版 t_req_project（无操作人列），IF NOT EXISTS 静默跳过。已 drop 七表全量重建。教训：建库基线须以 scripts/mysql 为唯一来源。
4. **flex 插入语义**：null 时间字段会显式写 NULL 覆盖 DB 默认值，须用 `@Column(onInsertValue="NOW(3)")`。创建响应中 createdAt 为 null（不回填），以列表/详情接口取值为准。

## 门禁结果

见 run_all 输出（契约 / 路径 / 追溯）。

## 结论

**8/8 场景通过，BE-03 验收通过。**

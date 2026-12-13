# 验收报告：TASK-20261213-rdmp-be05

> 执行人：Terra 位（Claude） · 2026-12-13 · rdmpdb / Boot 4.0.8 / mybatis-flex 1.11.8

## 场景执行结果

| 场景 | 结果 | 证据 |
|---|---|---|
| S1 编辑字段级留痕 | ✅ | version 1→2，priority P1；历史 2 条 UPDATE（title: 登录失败中文→new-title；priority: P2→P1，存 code）；updated_by=bob |
| S2 乐观锁冲突 | ✅ | 旧 version=1 → 1005 |
| S3 终态禁编辑 | ✅ | CLOSED → 1007 |
| S4 分页过滤 | ✅ | status=DRAFT & keyword=登录 → total=1 恰命中（id 倒序） |
| S5 分页边界 | ✅ | size=500→100；page=0&size=0→1/20 |
| S6 详情字典翻译 | ✅ | type DEFECT/缺陷/danger；status DRAFT/草稿；priority P2/P2 中 |
| S7 字典校验 | ✅ | NOT_A_TYPE → 1006 |

## 备注

- 乐观锁经 `@Column(version=true)` 由 flex 自动生成 `WHERE version=?`，0 行→1005（ADR-20261213-05）
- diff 历史与更新同事务，diff 先写后更，冲突回滚不留脏历史
- 中文标题经 mysql utf8mb4 客户端造数（Git Bash curl 中文 GBK 坑，已知环境问题）

## 结论

**7/7 场景通过，BE-05 验收通过。**

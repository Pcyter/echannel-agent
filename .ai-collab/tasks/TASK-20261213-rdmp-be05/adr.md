# ADR：编辑走字段级 diff 白名单 + flex UpdateEntity 乐观锁

| 字段 | 值 |
|---|---|
| 编号 | ADR-20261213-05 |
| 状态 | 已接受 |
| 关联任务 | TASK-20261213-rdmp-be05 |
| 决策人 | Opus |

## 背景

B02 要求编辑写字段级 diff 历史、乐观锁（1005）；终态禁编辑（1007）。status/reporter 不可经编辑通道变更（status 属流转域，reporter 属 BR-08 操作人口径）。

## 决策

1. 编辑请求体仅收白名单字段；逐字段与库中旧值比较，变化才写 UPDATE 历史（field/old/new，枚举存 code）
2. 更新用 `UpdateEntity.of(entity, version)`：生成 `WHERE id=? AND version=?`，影响 0 行抛 1005；version+1 由 flex 乐观锁注解/手动 set
3. 同事务写 N 条 UPDATE 历史 + 实体更新

## 理由

1. 白名单从根上杜绝越权字段（比事后剔除稳）
2. UpdateEntity 只 set 变化字段，避免全字段覆盖把并发方改动拍死

## 被否决的方案

| 方案 | 否决原因 |
|---|---|
| 全字段 updateById | 丢并发方改动，且 null 语义二义 |
| 先 select 校验 version 再 update | 竞态窗口，非真乐观锁 |

## 后果

- 正面：diff 精确、并发安全
- 负面 / 风险：无
- 需要人工复核的点：无

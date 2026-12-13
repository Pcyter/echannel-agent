# ADR：编号取号用序列表 + LAST_INSERT_ID，不引 Redis

| 字段 | 值 |
|---|---|
| 编号 | ADR-20261213-04 |
| 状态 | 已接受 |
| 关联任务 | TASK-20261213-rdmp-be04 |
| 决策人 | Opus |

## 背景

BR-01 要求编号当日自增跨天重置；BR-11 声明跳号可接受；并发创建下两个请求不得拿到同号（uk_req_code 兜底 + 重试）。

## 决策

`t_req_code_seq` 单行原子取号：`UPDATE seq=LAST_INSERT_ID(seq+1) WHERE stat_date=?`；0 行则 `INSERT IGNORE` 后重试；`SELECT LAST_INSERT_ID()` 取回**本连接**的值；日期键 Asia/Shanghai。取号与需求插入非同事务，uk 冲突重试 ≤3 次。

## 理由

1. LAST_INSERT_ID(expr) 是连接级原子操作，天然防并发同号，无需分布式锁
2. 不引 Redis（部署面最小化，方案 C 单机）
3. 跳号由 BR-11 显式豁免

## 被否决的方案

| 方案 | 否决原因 |
|---|---|
| Redis INCR | 引新组件，违背单机口径 |
| SELECT max+1 | 并发下同号，靠唯一键反复冲突 |
| 取号与插入同事务 | 回滚也占号（本就接受跳号，但无谓复杂） |

## 后果

- 正面：零外部依赖、并发安全
- 负面 / 风险：同日超 9999 号溢出（LPAD 截断致 uk 冲突循环）——本期量级不可能，不处理
- 需要人工复核的点：无

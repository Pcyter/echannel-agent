# 接口契约：BE-02 数据层（无 HTTP 接口）

| 字段 | 值 |
|---|---|
| 域前缀 | 不适用（本卡仅 DDL 与初始化数据） |
| 后端 Provider | `scripts/mysql/01_schema.sql`、`scripts/mysql/02_dict_init.sql` |
| 数据存储 | MySQL `rdmpdb`：t_req_project / t_req_requirement / t_req_comment / t_req_history / t_req_code_seq / t_sys_dict_type / t_sys_dict_item |

## 端点清单

无 HTTP 端点。数据契约见技术设计 §3.2 字段表，本卡为其唯一落库来源。

## 字段与口径（与 §3.2 逐字段一致，补充实现口径）

| 表 | 关键实现口径 |
|---|---|
| t_req_requirement | status/req_code 唯一键 uk_req_code；version INT DEFAULT 1；时间 DATETIME(3) |
| t_req_history | 无 deleted、无更新时间，追加型 |
| t_req_code_seq | stat_date DATE PK，seq 从 0 起（取号 +1 后为当日序号） |
| t_sys_dict_item | uk_dict_type_item(dict_type,item_code)；color 存 Element Plus 语义色字符串 |

## 高风险口径

- [x] **相似实体区分**：t_req_project.status（TINYINT 1/0）≠ t_req_requirement.status（VARCHAR 状态枚举）；项目归档 ≠ 需求 CLOSED（归档语义已裁决）
- [x] **查询条件白名单**：不适用
- [x] **格式口径**：时间 DATETIME(3)、时区 Asia/Shanghai（连接串 serverTimezone）；枚举一律存 code
- [x] **脱敏字段**：无（BR-10 评论不脱敏）
- [x] **写入语义**：字典初始化 INSERT IGNORE 幂等
- [x] **幂等与重试**：建表 IF NOT EXISTS；初始化 IGNORE，可重复执行
- [x] **主键来源**：全部 BIGINT AUTO（字典初始化数据不带显式 id，靠 IGNORE 去重）
- [x] **响应包装**：不适用

## 未迁移能力

| 能力 | 原因 | 前端/调用方处理 |
|---|---|---|
| 无 | 全新建表 | — |

## 调用样例

```bash
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/01_schema.sql
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/02_dict_init.sql
```

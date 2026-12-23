# RDMP 模拟测试数据报告

> 口径说明（2026-12-23）：项目管理能力已随 OpenSpec 变更 `remove-project-management` 整体下线——项目四接口（`/api/v1/projects` 创建/列表/详情/归档）返回 HTTP 404 + `code=1001`，`PROJECT_STATUS` 字典下线，需求不再带 `projectId`，对话工具目录收敛为 3 个需求工具。本文为历史交付记录，涉及项目的描述仅作追溯参考。


| 项 | 值 |
|---|---|
| 生成日期 | 2026-12-12 |
| 依据 | 《需求平台管理（RDMP）功能需求文档》RDMP-FRD-001 V1.2（7 张表 / 8 状态 / 11 错误码） |
| 生成脚本 | `generate_mock_data_rdmp.py`（Python 标准库，seed=20261212 可复现） |
| 造数口径 | 100 用户 / 日均活跃 50 / 3 条流转路径各 30 条每天 / 模拟 7 天 |
| 校验结果 | **12/12 PASS** |

## 1. 负载与造数规则

| 参数 | 取值 | 说明 |
|---|---|---|
| 用户池 | 100 人（u001~u100） | 平台用户规模 |
| 日均活跃 | 50 人 | 每天从 100 人中随机抽 50 人参与当天操作 |
| 需求编号 | `REQ-YYYYMMDD-XXXX` | 当日自增、跨天从 0001 重置，每天 90 条（0001~0090） |
| 模拟周期 | 2026-12-06 ~ 2026-12-12（7 天） | 每天 3 流程 × 30 条 = 90 条需求 |
| 审批人 reviewer | 5 人（rv01~rv05） | 80% 需求指定 reviewer 且保证 reviewer≠reporter（BR-12 软约束） |

**3 条流转路径**（各 30 条/天）：

| 流程 | 路径 | 流转次数 | 终态 |
|---|---|---|---|
| 正常闭环 normal | DRAFT→REVIEWING→SCHEDULED→DEVELOPING→ACCEPTED→CLOSED | 5 | CLOSED |
| 打回重提 rework | DRAFT→REVIEWING→REJECTED→DRAFT→REVIEWING→SCHEDULED→DEVELOPING→ACCEPTED→CLOSED | 8 | CLOSED |
| 取消 cancel | DRAFT→REVIEWING→CANCELLED | 2 | CANCELLED |

需求类型按 FEATURE/OPTIMIZATION/DEFECT/TECH = 45/25/20/10 权重分布；优先级按 P0/P1/P2/P3 = 10/25/50/15 分布；每条需求随机 0~3 条评论并同步写 COMMENT 历史。归档（冻结）项目 NXCH-DATA 下不挂需求，验证 FR-01-04 冻结语义。

## 2. 落库结果（7 张表）

| 表 | 行数 | 说明 |
|---|---:|---|
| t_req_project | 8 | 7 启用 + 1 归档冻结 |
| t_req_requirement | 630 | 7 天 × 90 条 |
| t_req_comment | 939 | 平均 1.49 条/需求 |
| t_req_history | 4,719 | CREATE + TRANSITION + COMMENT |
| t_req_code_seq | 7 | 每天一行，seq 均为 90 |
| t_sys_dict_type | 4 | 内置字典类型 |
| t_sys_dict_item | 18 | 内置字典项 |
| **合计** | **6,318** | — |

状态分布：CLOSED 420（normal+rework）、CANCELLED 210（cancel）。
类型分布：FEATURE 295 / OPTIMIZATION 157 / DEFECT 115 / TECH 63。
优先级分布：P0 68 / P1 127 / P2 325 / P3 110。

## 3. 校验明细（12/12 PASS）

| # | 检查项 | 结果 | 说明 |
|---|---|---|---|
| 1 | 需求总量 | PASS | 实际 630 / 期望 630 |
| 2 | 编号格式 | PASS | 非法编号 0 条 |
| 3 | 编号唯一 | PASS | 重复编号 0 条 |
| 4 | 编号跨天重置 | PASS | 7 天每日 seq 上限均为 90 |
| 5 | 终态分布 | PASS | CLOSED=420 / CANCELLED=210 |
| 6 | 枚举合法（字典 code） | PASS | 越界枚举 0 条（BR-14） |
| 7 | CREATE 历史齐全 | PASS | 缺 CREATE 历史 0 条 |
| 8 | version 与流转数一致 | PASS | 全部满足 version = 流转数+1（BR-04） |
| 9 | 审批软约束 | PASS | 疑似自提自批 0 条（BR-12） |
| 10 | accept_date 落位 | PASS | 已验收/关闭但无验收日 0 条 |
| 11 | 无孤儿评论/历史 | PASS | 孤儿评论 0 / 孤儿历史 0 |
| 12 | 冻结项目无需求 | PASS | 归档项目下需求 0 条（FR-01-04） |

## 4. 与容量基线的差异说明

本次历史膨胀系数 **2.95**（历史 4,719 / 业务表 1,599），高于原容量报告的 1.99。原因：原基线按"每需求平均 6 条历史"估算，而本次按真实流程造数——rework 路径单条需求就有 9 条历史（CREATE + 8 次流转），且 normal+rework 占 2/3，拉高了均值。属于数据真实反映，非缺陷。即便如此，630 条需求规模下 DB 仅约 6 千行，单机本地 MySQL 8 完全无压力。

## 5. 交付物

| 文件 | 用途 |
|---|---|
| `generate_mock_data_rdmp.py` | 造数 + 校验脚本，参数可调、seed 可复现 |
| `mock_rdmp.db` | SQLite 落库结果，可直接查询（结构对齐 RDMP 7 表） |
| `mock_rdmp_data.sql` | 标准 SQL INSERT 脚本（6,325 条），MySQL 8 / H2 `MODE=MySQL` 均可执行 |
| `mock_rdmp_result.json` | 机器可读的负载、分布、校验结果 |
| `mock_data_report.md` | 本报告 |

> 复现命令：`python generate_mock_data_rdmp.py --users 100 --dau 50 --per-flow 30 --days 7 --seed 20261212 --end-date 2026-12-12 --dir .`

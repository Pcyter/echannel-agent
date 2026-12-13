# ADR：测试分层——纯单测 + standalone MockMvc + 真库冒烟脚本

| 字段 | 值 |
|---|---|
| 编号 | ADR-20261213-13 |
| 状态 | 已接受 |
| 关联任务 | TASK-20261213-rdmp-be12 |
| 决策人 | Opus |

## 背景
Boot 4 starter-test 缺 @AutoConfigureMockMvc（本机已踩坑）；DDL 强 MySQL 特性；52 条 SIT 用例需 W8 联调。

## 决策
三层：①JUnit 纯单测（TransitionAction 状态机、ApiResponse/TraceContext）②standaloneSetup MockMvc 验控制器映射与异常→响应体 ③bash 冒烟脚本打真库真服务跑主链。不引 H2/Testcontainers。

## 理由
1. 状态机与错误映射是回归高风险点，纯单测秒级可跑
2. 真库行为（取号/乐观锁/引用扫描）冒烟脚本已实证，双套维护成本高

## 被否决的方案
| 方案 | 否决原因 |
|---|---|
| H2 集成测试 | 方言漂移（LAST_INSERT_ID/时间精度） |
| Testcontainers | 本机 Docker 可用性不稳，CI 未建 |

## 后果
- 正面：快、真、零新依赖
- 负面 / 风险：冒烟依赖本地环境（MySQL+8084 起动），CI 化后续补
- 需要人工复核的点：无

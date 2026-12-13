# 任务卡：RDMP BE-01 模块脚手架与独立启动

| 字段 | 值 |
|---|---|
| task_id | TASK-20261213-rdmp-be01 |
| 日期 | 2026-12-13 |
| 负责人（Opus） | Claude（Opus 位） |
| 档位 | L |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | docs/rdmp-deliverables 开发计划 BE-01；技术设计 §1/§2；决策记录 11 号（R1 锁版、Q2 CORS 兜底） |
| 关联任务 | 后续 BE-02（DDL）依赖本卡 |

## 目标与边界

**要解决什么：** 新建 `echannel-agent-rdmp` Maven 模块，独立启动（8084），响应包装 / TraceContext / 异常处理自持（零 app/core 依赖），为 BE-02 起的业务开发提供地基。

**不做什么（明确排除）：**
- 任何业务表、业务接口（BE-02+ 范围）
- starter 被 app 装配（方案 C 声明保留不启用，本卡不验证）
- 鉴权、幂等、审计（已裁决不在本期）

## 验收口径摘要

引用 `acceptance.feature` 场景 S1-S4：模块编译通过、应用可独立启动于 8084、`/actuator/health` 可达、探针接口返回统一响应体含 traceId。

## allowed_paths（Sol 只改这些）

```
echannel-agent-rdmp/**/*
pom.xml
.ai-collab/tasks/TASK-20261213-rdmp-be01/**
.ai-collab/contracts/path-whitelist.json
```

> 注：`pom.xml`（根）与白名单为 deny/allow 边界变更，已经用户 2026-12-13 口头放行（"继续"），记入决策日志。

## 分工与授标

| 角色 | 交付输入 | 回收产物 | 状态 |
|---|---|---|---|
| Sol | 本任务卡 + api-contract.md | commit + 构建自检摘要 | 进行中 |
| Terra | acceptance.feature | test-report.md | 进行中 |
| Luna | — | — | ~~未启用~~（roles.luna=false） |

## 决策日志（WARN / 打回 / 例外都记这里）

| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-13 | 判档 L（新模块新功能） | CLAUDE.md 档位表 | Opus |
| 2026-12-13 | 放行：新建 rdmp pom、根 pom 加 module、白名单加 `echannel-agent-rdmp/**/*` | 用户口头确认"继续"；deny 项需人工确认已履行 | 用户 |
| 2026-12-13 | 依赖版本：Boot 4.0.8（父 BOM）+ mybatis-flex-spring-boot4-starter 1.11.8 + mysql-connector-j（BOM 管） | 决策记录 11 号 R1 | Opus |
| 2026-12-13 | 数据源 Hikari 懒加载 + health 降级，MySQL 不在则启动不崩 | 技术设计 §7 R2 | Opus |
| 2026-12-13 | 全局 CORS 放行（Q2 兜底口径） | 决策记录 11 号 Q2 | Opus |

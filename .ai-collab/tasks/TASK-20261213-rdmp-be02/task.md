# 任务卡：RDMP BE-02 DDL 建表与字典初始化

| 字段 | 值 |
|---|---|
| task_id | TASK-20261213-rdmp-be02 |
| 日期 | 2026-12-13 |
| 负责人（Opus） | Claude（Opus 位） |
| 档位 | M |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | docs/rdmp-deliverables 开发计划 BE-02；技术设计 §3.2（7 张表） |
| 关联任务 | 依赖 TASK-20261213-rdmp-be01（已放行）；后续 BE-03/04 依赖本卡 |

## 目标与边界

**要解决什么：** 在本地 MySQL `rdmpdb`（root/123456，环境变量优先）落地 7 张表 DDL 与 4 类字典初始化数据，并让 rdmp 应用默认数据源指向 rdmpdb。

**不做什么（明确排除）：**
- 任何业务接口与 Mapper（BE-03+ 范围）
- 生产库执行（仅本地 rdmpdb；上线由 G2 门槛人工执行）
- 字典 AUDIT 表（Q6 已裁决本期不接）

## 验收口径摘要

引用 `acceptance.feature` 场景 S1-S4：脚本可重复执行、7 表齐备、字典 4 类型初始化、应用连库 health UP。

## allowed_paths（Sol 只改这些）

```
scripts/mysql/**/*
echannel-agent-rdmp/src/main/resources/application.yml
.ai-collab/tasks/TASK-20261213-rdmp-be02/**
```

## 分工与授标

| 角色 | 交付输入 | 回收产物 | 状态 |
|---|---|---|---|
| Sol | 本任务卡 | commit + DDL 执行记录 | 进行中 |
| Terra | acceptance.feature | test-report.md | 进行中 |
| Luna | — | — | ~~未启用~~（roles.luna=false） |

## 决策日志（WARN / 打回 / 例外都记这里）

| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-13 | 判档 M（纯新增脚本+单配置文件） | CLAUDE.md 档位表 | Opus |
| 2026-12-13 | 本地凭据 root/123456，yml 默认值仅本地开发用，生产走环境变量 | 用户口头提供；技术设计 §7 安全 | 用户/Opus |
| 2026-12-13 | DDL 幂等（IF NOT EXISTS / INSERT IGNORE），支持重复执行 | 本地开发便利，不影响首次语义 | Opus |
| 2026-12-13 | 字典颜色沿用 Element Plus tag 语义色字符串 | H06 前端直接映射 | Opus |
| 2026-12-13 | WARN：Windows mysql 客户端默认 GBK 读 UTF-8 脚本致乱码 | 已用 --default-character-set=utf8mb4 重灌修复，脚本头注明 | Terra |
| 2026-12-13 | rdmp pom 显式补 spring-boot-starter-jdbc | flex starter 的 jdbc 依赖为 optional 不传递，无它则 DataSource/Hikari 不装配 | Opus |
| 2026-12-13 | 补全 WorkBuddy 半成品 MDC（import + put）并去重 import | 其半成品状态编译必挂，阻塞本任务 S4；意图与 logback %X{traceId} 一致 | Opus |

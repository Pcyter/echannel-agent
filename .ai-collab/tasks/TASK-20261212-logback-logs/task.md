# 任务卡：logback 日志落盘到项目根 logs/

| 字段 | 值 |
|---|---|
| task_id | TASK-20261212-logback-logs |
| 日期 | 2026-12-12 |
| 负责人（Opus） | Opus（Claude） |
| 档位 | M |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | 用户会话需求：新增 slf4j/logback 配置，日志文件放项目根目录 logs/ |
| 关联任务 | 无 |

## 目标与边界

**要解决什么：** 增加 `logback-spring.xml`，使应用日志在控制台之外落盘到项目根目录 `logs/`，并适配多实例（8081/8082/8083）并发运行。

**不做什么（明确排除）：**
- 不改 pom（logback 由 spring-boot-starter 传递引入）
- 不迁移 `logging.level.*` 到 XML（级别仍由 application.yml 注入）
- 不做 AUDIT 独立日志文件
- 不验证真实滚动/压缩行为（只静态断言策略声明）

## 验收口径摘要

见 `acceptance.feature` 场景 1–4。

## allowed_paths（Sol 只改这些）

```
echannel-agent-app/src/main/resources/logback-spring.xml
.gitignore
.ai-collab/tasks/TASK-20261212-logback-logs/
```

## 分工与授标

| 角色 | 交付输入 | 回收产物 | 状态 |
|---|---|---|---|
| Sol | 本任务卡 + api-contract.md | logback-spring.xml + .gitignore 改动 + 构建自检 | 完成 |
| Terra | acceptance.feature | test-report.md | 完成 |
| ~~Luna~~ | 未启用（project.json roles.luna=false） | — | — |

## 决策日志（WARN / 打回 / 例外都记这里）

| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-12 | 判档 M | 新增配置文件非纯 bugfix，单模块 2 文件，符合 M 档 | Opus |
| 2026-12-12 | 日志文件名带端口 | 本地 3 实例同根目录并发，防多进程滚动互踩 | Opus |
| 2026-12-12 | 相对路径 logs/ + LOG_DIR 环境变量逃生口 | run-local.sh 启动前 cd 到 git 根；IDE 直启工作目录不同时可用 LOG_DIR 覆盖 | Opus |
| 2026-12-13 | WARN：取证为 .md 日志片段而非图片 | project.json roles.luna=false（无前端），按角色裁剪以日志片段取证 | Terra |
| 2026-12-13 | WARN 已消除：commit 回填 8fb54e5 | 实现文件（logback-spring.xml + .gitignore）已随会话期配置提交 | Opus |

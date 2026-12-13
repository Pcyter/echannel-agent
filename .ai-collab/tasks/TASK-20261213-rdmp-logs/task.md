# 任务卡：rdmp 模块日志落盘到项目根 logs/

| 字段 | 值 |
|---|---|
| task_id | TASK-20261213-rdmp-logs |
| 日期 | 2026-12-13 |
| 负责人（Opus） | Opus（Claude） |
| 档位 | M |
| 类型 | 新增 |
| 状态 | 已放行 |
| 关联需求 | TASK-20261212-logback-logs 验收遗留：echannel-agent-rdmp（8084 独立部署）无 logback 配置，日志不落盘 |
| 关联任务 | 前置 TASK-20261212-logback-logs（app 模块同构方案）；并行 TASK-20261213-rdmp-be02（DDL，无路径交集） |

## 目标与边界

**要解决什么：** 给 echannel-agent-rdmp 增加 logback-spring.xml，日志落盘到项目根 `logs/`（文件名 `echannel-agent-rdmp-<port>.log`），并让 TraceContext 同步 MDC 使 pattern 的 traceId 列在请求线程内有值。

**不做什么（明确排除）：**
- 不改 rdmp 的 pom（logback 由 starter 传递引入）
- 不动 application.yml（BE-02 会话在途修改数据源，避免冲突）
- 不迁移 logging.level 到 XML

## 验收口径摘要

见 `acceptance.feature` 场景 1–4。

## allowed_paths（Sol 只改这些）

```
echannel-agent-rdmp/src/main/resources/logback-spring.xml
echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/trace/TraceContext.java
.ai-collab/tasks/TASK-20261213-rdmp-logs/
```

## 分工与授标

| 角色 | 交付输入 | 回收产物 | 状态 |
|---|---|---|---|
| Sol | 本任务卡 + api-contract.md | logback-spring.xml + TraceContext MDC 同步 + 构建自检 | 完成 |
| Terra | acceptance.feature | test-report.md | 完成 |
| ~~Luna~~ | 未启用（project.json roles.luna=false） | — | — |

## 决策日志（WARN / 打回 / 例外都记这里）

| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-13 | 判档 M | 单模块 2 文件新增 | Opus |
| 2026-12-13 | TraceContext 增加 MDC.put/remove | 原实现纯 ThreadLocal，`%X{traceId}` 恒为空；2 行同步使日志 traceId 列可用 | Opus |
| 2026-12-13 | 文件名 echannel-agent-rdmp-<port>.log | 与 app 实例（8081-8083）明确区分 | Opus |
| 2026-12-13 | 白名单无需扩（已含 echannel-agent-rdmp） | BE-01 会话已提交 allow 项与 pom 例外 | Opus |
| 2026-12-13 | WARN：取证为 .md 日志片段而非图片 | roles.luna=false（无前端），按角色裁剪以日志片段取证 | Terra |
| 2026-12-13 | WARN：commit 暂空 | 待与 BE-02 会话错峰提交后回填（避免混入其在途改动） | Opus |
| 2026-12-13 | 整包 mvn 编译被 BE-02 在途代码阻断，采用 javac 定向编译验证 | ProjectService.java:75 编译错误属 BE-02 未完成代码，非本任务改动；BE-02 完成后整包编译自动覆盖 | Terra |
| 2026-12-13 | TraceContext.java 已随 BE-02 的 10a4a6c 入库（并发会话卷入）；其余文件提交 2d157c1 | 两会话共享工作区，文件级归属以决策日志为准 | Opus |

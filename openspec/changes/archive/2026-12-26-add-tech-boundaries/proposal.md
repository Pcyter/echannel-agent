# Proposal: 把"取舍说明"改写成本项目的技术选型边界

## Why

规约原先有一节 `## 与 echannel-cloud 规约的差异`，用"保留 / 改写 / 删除"三张清单解释**为什么有些条款没有**。这节有两个问题：

1. **夹着别的项目名和版本**（`echannel-cloud` v2.0），读的人会以为本项目要跟着它走，甚至去那个项目里找依据；
2. **它讲的是"别人有什么、我们删了什么"**，而不是"我们是什么"。删掉之后，读者又失去"为什么这里没有分布式事务/调度/配置中心"的判断依据。

本次把这节的信息**改写成本项目第一人称的选型边界**，只讲本项目做什么、不做什么、为什么，不出现任何其他项目名称。

## What Changes

- 新增 `## 技术选型边界（本项目不做的事）`，`B1`–`B8` 共 8 条，逐条锚定仓库事实：
  - B1 服务间只用 A2A + MCP，地址走配置（`RDMP_BASE_URL`、`agent.a2a.runtime-url`），不引注册中心与第二套 RPC；
  - B2 配置只来自 `echannel-agent-config` + 环境变量，不引配置中心；
  - B3 不做分布式事务（状态机 + 幂等键）；
  - B4 单库单表 `rdmpdb`（MySQL + MyBatis-Flex），不做分库分表；
  - B5 定时任务用进程内调度（`ChatStreamController` 的 `ScheduledExecutorService`），不引调度平台；
  - B6 JSON 只用 Jackson 2.21.8；
  - B7 不做 `serialVersionUID` 全量强制（`record` 契约无该字段，仅 Lombok 可序列化类需要）；
  - B8【推荐】缓存只用 Redis，不引本地缓存框架。
- 版本升 v1.0.4，变更日志记一条。
- 不出现 `echannel-cloud` 或任何其他项目名称、版本号、条款号。

## Capabilities

无规格变更：只增加一节项目内约定并补事实锚点，主规格 7 条要求不变，`.openspec.yaml` 设 `skip_specs: true`。

## Impact

- 文档：`.claude/skills/dev-standards/SKILL.md`（v1.0.4）。
- 代码/构建：无。
- 与并行工作线的关系：对方删掉的"差异"章节不再恢复；其承载的信息以本节的形式回到正文，且去掉了外部项目指向。

# Proposal: 补充 agentscope + harness v1.3 架构与分支说明

## Why

README 已有 `graph-v1.0` 与 `agentscope + graph v1.1` 的版本摘要，也包含 Harness 配置和调用链细节，但缺少 `agentscope + harness v1.3` 的整体版本视图。与此同时，`main`、`monolith`、`pyagent` 代表不同的部署形态甚至不同语言实现，当前 README 只描述主线，容易让读者把其他分支误认为普通功能分支，或把单体、Python 分支的目录、端口和接口口径套用到主线。

## What Changes

- 在 `README.md` 的「版本说明」中新增 `agentscope + harness v1.3` 条目，按当前 `main` 的已实现事实说明 HarnessAgent 运行时、五服务拓扑、Graph 审批、A2A/AG-UI、数据存储、安全治理与可选分布式能力，并明确默认配置、降级边界和本版本不包含项。
- 新增面向读者的 v1.3 架构说明：用架构图和分层清单讲清 Vue 控制台、网关、app、runtime、graph、rdmp、MySQL/Redis/Docker 之间的关系，区分对话链、Graph 审批链和需求数据面，并链接到已有的接口、配置、SSE 与 Graph 章节，避免重复维护命令和参数表。
- 新增 Git 分支与实现变体说明：分别介绍 `main`、`graph-v1.0`、`monolith`、`pyagent` 的定位、技术栈、进程/端口、主要入口与适用场景；明确 `monolith` 是模块化单体而非删除全部 Maven 模块，`pyagent` 是 Python 主工程且已移除 Java 实现。
- 说明分支与独立检出目录的关系：同一远端可包含多个实现分支，不同工作区可能停留在不同分支；阅读、构建和提交流程前应先确认当前分支，不把其他分支的 README、端口、启动命令或模块结构当作 `main` 的现状，也不承诺各分支功能实时对齐。
- 统一版本名为 `agentscope + harness v1.3`（将用户输入的 `agentscop` 规范为项目已使用的 `AgentScope` 拼写）。
- 非 **BREAKING**：只修改 README 与本变更的 OpenSpec 规划制品，不修改代码、接口、配置、依赖、数据库结构或 Git 分支。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

无。本次仅补齐文档导航、版本与架构说明，不改变任何系统行为；`.openspec.yaml` 置 `skip_specs: true`，不编写行为规格增量。

## Impact

- **文档**：仅 `README.md`；不重写现有接口、命令和配置章节，必要时只增加交叉链接与消除分支歧义的说明。
- **代码 / 接口 / 配置 / 数据**：无变更。
- **依赖与部署**：无新增；文档中的 JDK、Spring Boot、AgentScope、Python、端口和依赖版本以对应分支当前文件为准。
- **核对范围**：`main` 的根 `pom.xml`、runtime 配置与 Harness 装配代码、现有 OpenSpec 规格；`monolith` 与 `pyagent` 的远端分支/独立工作区 README、构建文件和目录结构。

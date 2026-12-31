# Design

## Context

见 `proposal.md` 的 Why。本次只改 `README.md`，但 README 同时承担版本索引、架构入口、运行手册和分支导航职责，且当前工作区、`monolith`、`pyagent` 分别是同一远端仓库的不同分支检出。已核实的事实来源包括：

- `main`：根 `pom.xml` 的 7 个 Maven 模块、JDK 21、Spring Boot 4.2.1、AgentScope `2.0.5` 与 `agentscope-harness`；`echannel-agent-runtime/src/main/resources/application.yml` 的 Harness 默认值；`HarnessAgentFactory` 的工作区、Plan Mode、子 Agent、Docker 沙箱、压缩和状态装配；现有 `docs/ARCHITECTURE.md` §9 的五进程拓扑。
- `monolith`：远端分支 `origin/monolith`（SHA `60450e1`，独立目录 `E:\workspace\echannel-agent-monolith`），保留 6 个 Maven 子模块，但由 app 聚合启动为单进程、默认 8080；`agent.runtime.mode=embedded`、`agent.workflow-tools.mode=inprocess`，旧 `/api/{agent,rdmp,graph,runtime}/**` 前缀在进程内分发。
- `pyagent`：远端分支 `origin/pyagent`（SHA `872b35d`，独立目录 `E:\workspace\echannel-agent-py`），Python 3.12、FastAPI、LangChain/LangGraph；单进程双端口 `9080` 网关与 `9081` 内部直连，Java/Maven 实现已从该分支移除。
- `graph-v1.0`：远端保留的 Graph v1.0 历史/版本分支（SHA `ea06f0e`），其能力已并入主线版本叙述；当前 `main` 是文档更新目标。

当前 `README.md` 已有 Harness 配置、调用链、Graph、A2A/AG-UI 等细节，新增内容应做"总览与导航"，不能复制成第二套易漂移的运行手册。

## Goals / Non-Goals

**Goals:**

- 在 README 版本说明中形成 `agentscope + harness v1.3` 的完整摘要，使读者先理解 v1.3 的运行时升级、部署拓扑、安全边界和可选能力，再跳转到详细章节。
- 用一张当前主线架构图和三条关键链路说明系统组成：Web → Gateway → 后端服务；对话链；Graph 审批与只读分析委托链。
- 明确 Git 分支/独立工作区的区别，给出 `main`、`graph-v1.0`、`monolith`、`pyagent` 的定位、技术栈、运行形态和适用场景，并提示切换分支时以该分支文件为准。
- 所有事实可由当前分支源码、配置、README、OpenSpec 规格或远端分支提交验证；无法在 `main` 验证的分支事实明确标注其所属分支。

**Non-Goals:**

- 不重写 README 的启动命令、配置表、接口表、SSE 帧定义和验收步骤；不修改 `docs/ARCHITECTURE.md`。
- 不把 `monolith` 或 `pyagent` 的端口、命令、目录结构合并进 `main` 的运行说明。
- 不承诺各分支功能同步、兼容或持续维护；不创建、删除、合并、推送任何 Git 分支。
- 不新增行为规格，因为系统代码和外部契约不变。

## Decisions

### 1. 版本条目放在现有版本序列末尾，架构总览紧跟其后

在 `## 版本说明` 中新增 `### agentscope + harness v1.3`，位于 `agentscope + graph v1.1` 之后；版本条目只写交付摘要和边界，详细参数继续链接到现有「Harness 对话底座与运维配置」「模块结构」「对话流式调用链」「需求审批 Graph 工作流」「A2A / AG-UI 协议分工」等章节。

另在版本说明之后、`## 模块结构` 之前新增 `## 系统架构总览（agentscope + harness v1.3）` 和 `## Git 分支与实现变体`。备选方案是把所有内容压进版本条目；否决原因是版本条目会过长，且分支说明属于仓库导航而非单一版本能力。

### 2. 架构说明采用"图 + 分层表 + 链路边界"，不复制配置明细

架构图使用 Mermaid，只表达当前 `main` 的五服务、前端、MySQL、Redis、Docker 沙箱及关键调用方向。分层表按渠道层、网关层、接入编排层、智能运行时层、工作流层、数据平台层、共享底座层组织。三条链路分别说明：

1. 对话：Web → Gateway `:8080` → app `:8081` → 内嵌或 A2A runtime `:8082` → HarnessAgent/工具 → RDMP `:8084`。
2. 审批：Web/Gateway → graph `:8085` → StateGraph/HITL/检查点；分析节点可单向 A2A 委托 runtime，落库走 RDMP 受控工具。
3. 数据与治理：RDMP 自有 MySQL，会话/历史和分布式状态可使用 Redis，模型出站统一经守门，写操作保持授权与唯一出口。

具体默认值和环境变量仍引用现有配置章节，避免 README 内出现两份默认值。

### 3. 分支说明以"同一远端的实现变体"为口径，并要求读者先确认分支

新增分支表，列至少包含：分支、定位、技术栈/构建、进程与入口、适用场景、注意事项。写作时采用以下已核实口径：

| 分支 | 文档口径 |
| --- | --- |
| `main` | 当前主线，JDK 21 + Spring Boot 4.2.1 多模块五服务；本 README 与 v1.3 架构说明的目标分支。 |
| `graph-v1.0` | Graph 需求审批工作流的版本分支/历史快照；能力已在主线 README 的 `graph-v1.0` 与后续版本章节中叙述。 |
| `monolith` | Java 模块化单体分支：保留 Maven 模块边界但单进程聚合启动，默认 `:8080`，进程内调用与旧前缀兼容；不是已删除全部模块的单模块工程。 |
| `pyagent` | Python 实现分支：FastAPI + LangChain + LangGraph，单进程双端口 `9080/9081`，前端仍独立；该分支已移除 Java/Maven 主工程。 |

同时写明：当前机器上的 `E:\workspace\echannel-agent`、`echannel-agent-monolith`、`echannel-agent-py` 是同一远端仓库的不同检出目录；在某个目录执行 `git branch --show-current`、阅读该目录 README 和构建文件后再操作。远端分支引用未 fetch 时，可用 `git fetch origin` 更新，不据过期的本地分支列表判断远端不存在。

### 4. 事实标注与链接策略

- v1.3 能力以 `main` 当前工作区为准；Harness 相关行为与 `openspec/specs/harness-agent-runtime/spec.md` 保持一致。
- 分支专属事实标注"该口径仅适用于 `monolith`/`pyagent` 分支"，并链接到对应分支 README 或源码路径；不使用会随分支切换失效的相对源码链接作为唯一依据。
- README 内链接使用仓库相对路径或现有标题锚点；跨分支目录不作为 Markdown 相对链接，因为它们不在同一个工作树中。
- 对未在本次核实中证明的内容（如 v1.3 具体发布日期、生产部署拓扑、分支未来维护计划）不写成确定事实，可用"当前分支""截至本次文档核对"等限定语。

## Risks / Trade-offs

- [README 同时描述多个分支容易造成端口/命令混淆] → 分支表明确"仅适用于该分支"，主运行章节继续只描述 `main`，分支段落不复制可执行命令，只给定位和入口。
- [分支会继续演进，文档可能再次过期] → 在分支章节开头写明核对日期与事实来源，任务中加入实施时重新执行 `git ls-remote`、`git branch -avv` 和读取分支 README/构建文件的校验步骤；不承诺实时同步。
- [架构图与详细章节重复导致维护成本] → 图和表只保留稳定的组件、方向和边界；参数、接口、错误码、SSE 帧仍以详细章节为准并通过锚点跳转。
- [`monolith` 名称易被误解为单 Maven 模块] → 明确它是"模块化单体"：模块目录保留，部署进程和可执行产物收敛；同时说明 `slim v1.1` 后删除独立网关模块与独立启动包的分支口径。
- [中文 Windows 控制台显示旧分支 README 乱码] → 文档结论以 Git 中的 UTF-8 文件、构建配置和可执行源码为准；实施时读取分支文件使用 UTF-8 或 `git show`，不把乱码输出作为事实来源。

## Migration Plan

1. 本变更仅生成规划制品；评审通过后由 apply 流程修改 `README.md`。
2. 实施时先重新确认 `main` 工作区干净范围和远端分支 SHA，再插入章节。
3. 文档改动不需要数据迁移、配置变更或服务重启。
4. 回滚方式为还原 `README.md`；OpenSpec 规划制品可按项目流程归档或撤销，不影响系统运行。

## Open Questions

无。用户已明确要求说明 `monolith` 与 `pyagent`；分支事实通过同一远端仓库和相邻检出目录核实。若实施时远端分支已更新，以实施当日的分支文件为准并更新措辞。

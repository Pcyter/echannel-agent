# Tasks

## 1. 实施前事实复核

- [x] 1.1 在 `E:\workspace\echannel-agent` 执行 `git status --short --branch`、`git branch -vv`、`git ls-remote --heads origin`，确认 README 修改位于 `main` 工作区且远端存在 `graph-v1.0`、`monolith`、`pyagent`；若工作区有他人未提交改动，先记录范围，只编辑 `README.md`。
- [x] 1.2 复核 `main` 的 v1.3 架构事实：根 `pom.xml` 的模块/JDK/AgentScope 版本，`echannel-agent-runtime/src/main/resources/application.yml` 的 `agent.harness.*` 默认值，`HarnessAgentFactory` 的工作区/Plan Mode/子 Agent/沙箱/压缩/状态装配，以及 `openspec/specs/harness-agent-runtime/spec.md` 的行为边界；验证 README 草稿中的端口、模块名、默认模式和能力词均有来源。
- [x] 1.3 复核分支事实：在 `E:\workspace\echannel-agent-monolith` 执行 `git branch --show-current` 并读取 `pom.xml`、`echannel-agent-app/src/main/resources/application.yml`、README 版本段；在 `E:\workspace\echannel-agent-py` 执行同样检查并读取 `pyproject.toml`、`pyagent/config.py`、`pyagent/main.py`、README；验证 `monolith` 为 Java 模块化单体/8080/进程内调用，`pyagent` 为 Python 3.12/FastAPI/LangChain/LangGraph/9080+9081，不沿用旧本地引用或过期记忆。

## 2. README 版本与架构说明落地

- [x] 2.1 在 `README.md` 的 `### agentscope + graph v1.1` 之后新增 `### agentscope + harness v1.3`，概述 HarnessAgent 工程化运行时、五服务架构、Graph/HITL、A2A/AG-UI、会话/状态存储、Docker 沙箱、默认拒绝授权、守门与降级边界；验证版本名统一为 `agentscope + harness v1.3`，且明确本版本不包含审计落库、脱敏可逆映射表、审批落库与消息通知等既有未实现项。
- [x] 2.2 在「版本说明」之后、`## 模块结构` 之前新增 `## 系统架构总览（agentscope + harness v1.3）`，加入一张当前 `main` 架构 Mermaid 图和分层职责表，覆盖 `echannel-agent-web`、gateway `:8080`、app `:8081`、runtime `:8082`、rdmp `:8084`、graph `:8085`、MySQL、Redis 与 Docker 沙箱；验证图中组件、端口和箭头方向与 `docs/ARCHITECTURE.md` §9、各模块配置一致。
- [x] 2.3 在架构总览中用简短小节区分三条链路：对话链路、Graph 审批与 A2A 只读委托链路、RDMP 数据/安全治理链路，并链接到 README 既有「对话流式调用链」「需求审批 Graph 工作流」「A2A / AG-UI 协议分工」「安全设计落地位置」章节；验证不重复复制接口参数、配置表和 SSE 帧定义，所有锚点标题真实存在。
- [x] 2.4 明确 Harness v1.3 的运行边界：`agent.harness.mode=harness` 默认启用，`legacy` 可回退裸 ReActAgent；沙箱不可用不回退宿主 shell；工作区按 `(userId, sessionId)` 隔离；分布式状态默认关闭，多副本需 Redis 分布式底座与清理策略；验证这些表述与 README 现有「Harness 对话底座与运维配置」及 `harness-agent-runtime` 规格一致，不新增无源码依据的能力承诺。

## 3. Git 分支与实现变体说明

- [x] 3.1 在 README 新增 `## Git 分支与实现变体`（建议放在架构总览之后、`## 模块结构` 之前，或作为架构总览的同级章节），用表格说明 `main`、`graph-v1.0`、`monolith`、`pyagent` 的定位、技术栈、进程/端口、入口/构建方式与适用场景；验证每条分支说明标注其适用分支，避免把分支专属端口和命令误写成 `main` 现状。
- [x] 3.2 为 `monolith` 明确"模块化单体"口径：保留 Maven 模块目录，但 app 聚合为单进程单可执行产物、默认 8080、旧 `/api/{agent,rdmp,graph,runtime}/**` 前缀进程内分发、运行时与工作流协作改为进程内调用；如 README 引用 `slim v1.1`，说明其进一步删除独立网关模块与独立启动包；验证不把它描述成"所有 Maven 模块已删除"。
- [x] 3.3 为 `pyagent` 明确 Python 分支口径：Python 3.12+、FastAPI、LangChain/LangGraph、SQLAlchemy、单进程双端口 `9080/9081`、保留独立 Vue 前端；说明该分支已移除 Java/Maven 主工程，前端代理需指向 9080 或设置 `VITE_GATEWAY_URL`；验证这些命令/端口只出现在 `pyagent` 分支说明中，并提示以该分支 README 为准。
- [x] 3.4 增加多工作区使用提示：说明 `E:\workspace\echannel-agent`、`E:\workspace\echannel-agent-monolith`、`E:\workspace\echannel-agent-py` 是同一远端仓库的不同检出目录，阅读或构建前先执行 `git branch --show-current`，跨目录不是同一个工作树；验证文档不把相邻目录写成当前仓库内的子目录，也不提供未经确认的删除、合并或推送操作。

## 4. 文档质量与验证

- [x] 4.1 通读新增和相邻章节，统一中文术语、端口、版本号和代码标识；检查 Markdown 标题层级、表格列数、Mermaid 语法和目录锚点；验证 README 可被正常预览，新增内部链接均能定位。
- [x] 4.2 运行 `openspec validate document-agentscope-harness-v1-3 --strict`，确认 `skip_specs: true` 的纯文档变更校验通过；若校验提示缺少规格，检查 `.openspec.yaml` 中 `skip_specs: true` 是否仍存在。
- [x] 4.3 运行 `git diff --check` 与 `git diff -- README.md`，确认无尾随空白、无意外删除既有运行说明、无代码/配置文件改动；验证本次实施范围仅包含 `README.md` 与本 OpenSpec 变更目录（若任务在归档前执行）。
- [x] 4.4 对新增内容做事实抽查：搜索 README 中出现的关键标识（如 `HarnessAgent`、`agentscope-harness`、`:8085`、`9080`、`9081`、`monolith`、`pyagent`、`VITE_GATEWAY_URL`），确认每个标识能在 `main` 或对应分支的源码/配置/README 中找到依据；验证没有把 `pyagent` 的 9080/9081 或 `monolith` 的 8080 混写到 `main` 五服务启动表。

## Workflow follow-up

- 按项目评审流程提交 README 与 OpenSpec 变更；评审通过后再执行归档。由于 `skip_specs: true`，归档时不需要同步 `openspec/specs/` 主规格。
- 若实施当日 `monolith` 或 `pyagent` 远端分支已有新提交，先更新分支事实再定稿，并在 README 分支说明中保留"以对应分支当前文件为准"的限定。

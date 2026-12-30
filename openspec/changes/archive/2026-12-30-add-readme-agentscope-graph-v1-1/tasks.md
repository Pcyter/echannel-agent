# Tasks

## 1. 事实核对（版本说明只写代码/规格/提交已证明的能力）

- [x] 1.1 按 `design.md` D4 表逐条复核对话侧断言：`AgentScopeDialogueRuntime` 的 `@Primary` 与 `ReActAgent` 装配、`AgentScopeModelAdapter` → `GuardedModelGateway` 出网路径、4 个需求工具类存在（`RequirementCreateTool`/`QueryTool`/`ApproveTool`/`RejectTool`）、`AuthorizingAgentTool` 默认拒绝与白名单、`RdmpClient` 唯一写出口、`agent.runtime.mode` 分支位置；验证：`Grep` 逐个命中，且与 `openspec/specs/rdmp-dialogue-tool-calling/spec.md`、`agent-dialogue-memory-reasoning/spec.md` 一致
- [x] 1.2 复核思考过程与响应结构断言：`thinking`/`result`/`error` 三帧、五阶段枚举、最多 5 条摘要、零 `thinking` 帧才回退、可选 `status`/`steps`/`clarification`；验证：对照 `chat-thinking-progress`、`chat-response-traceability` 规格与 `README.md` 对应段落，数值与阶段名一致
- [x] 1.3 复核控制台与历史断言：7 天 / 50 会话 / 50 轮 / 60 字、`X-User-Id` 隔离、Redis 降级空列表、每次进入新建会话、运维台只读降级、需求结果大模型分解并可退回原始结果；验证：对照 `README.md` 关键配置表、`chat-conversation-history`、`ops-console-view`、`requirement-result-decomposition` 规格及归档目录名/提交号（`a729d51`、`e4d2999`、`85c2d4f`）存在
- [x] 1.4 复核 Graph、互联与治理断言：graph-v1.0 承接关系、A2A `SendMessage` 返 `working` 与三段超时、AG-UI 可选开关、五服务 `service.started`（实际端口 + `costMs` 可关）、`%mask` 与 `traceId` 贯穿、网关令牌桶仅拦 `/api/agent/**`（10 / 5/s、429 + `code=4290`）、前端默认超时、`dev-standards` A/P/B 三支与版本变更日志、模块 9→7、内存态审批下线；验证：对照 `application.yml:60-64`、`RateLimitFilter.java`、`dev-standards/spec.md`、归档目录与提交 `8eb8b62`/`ff26de8`/`6eef9f7`/`ad203a3` 逐项成立
- [x] 1.5 确认两项在飞变更确未落地，避免误写为已交付：`convert-to-monolith`（0/24）与 `adopt-harness-agent`（0/21）任务全未勾选，代码仍是 7 模块 5 进程与裸 `ReActAgent`；验证：`openspec list --json` 显示两者 `completedTasks=0`，`pom.xml` 仍为 `packaging=pom` 聚合

## 2. README 版本说明落地

- [x] 2.1 在 `README.md` 的 `### graph-v1.0` 条目之后、`## 模块结构` 之前插入 `### agentscope + graph v1.1` 条目，正文按 `design.md` D5 给定文本粘贴（版本名保留字面 `agentscope + graph`，版本号 `v1.1`）；验证：`Select-String -LiteralPath README.md -Pattern '^### agentscope \+ graph v1.1$'` 命中，且该行在 `### graph-v1.0` 之后、`## 模块结构` 之前的行号区间内
- [x] 2.2 保持版本条目结构与该章节惯例一致：六条加粗能力要点 → `**本版本不包含**` → 细节索引句；Graph 一段只写「见 graph-v1.0」不重述四节点/HITL/检查点；验证：通读新增段，未出现 `submit → analyze`、`interruptBefore` 等 V1.0 正文内容
- [x] 2.3 统一术语与写法：`AgentScope`、`ReActAgent`、`GuardedModelGateway`、`AuthorizingAgentTool`、`RdmpClient`、`StateGraph` 与既有章节写法完全一致，全部中文叙述、保留准确英文标识，不出现未实现承诺（单模块、单进程、HarnessAgent、沙箱）；验证：逐词与 `README.md` 既有出现形式比对，`Grep` 无 `HarnessAgent`、`单模块`、`8082` 以外新端口等越界表述
- [x] 2.4 `graph-v1.0` 条目与其它章节零改动：仅新增上述段落；验证：`git diff -- README.md` 中无删除行，新增行全部落在 `### graph-v1.0` 之后

## 3. 交付验证

- [x] 3.1 校验章节引用可定位：`#graph-v10`、`#尚未实现按-p0-清单`、`#需求审批-graph-工作流8085` 为既有已用锚点，新增的 `#接口`、`#思考过程展示sse`、`#关键配置` 需与对应标题按 GitHub 规则比对，任一对不上即改为「见『X』章节」纯文本引用；验证：被引用标题在 `README.md` 中逐一命中，且无残留不可解析锚点
- [x] 3.2 运行 `openspec validate add-readme-agentscope-graph-v1-1 --strict`；验证：命令退出码为 0、无 error（`skip_specs: true` 的纯文档变更）
- [x] 3.3 抽查新增段落中的每个能力名/路径标识在仓库中确实存在（如 `RequirementApproveTool`、`/api/v1/chat/stream`、`/api/v1/conversations`、`4290`、`t_req_project`、`VITE_AGUI_ENABLED`、`agent.startup.report.enabled`）；验证：每个标识检索至少 1 处命中，无凭空撰写的能力名

## Workflow follow-up

- 按项目评审要求评审后归档本次变更；`skip_specs: true`，归档时无需同步主规格。
- 后续版本（如 v1.2）在 `## 版本说明` 章节按同一结构追加条目；`convert-to-monolith`、`adopt-harness-agent` 各自归档后再决定是否合入 v1.2。

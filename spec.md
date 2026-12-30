# echannel-agent 内网演示产品需求规格（spec.md）

## 1. 文档信息

| 项 | 值 |
|---|---|
| 文档名称 | echannel-agent 内网演示产品需求规格 |
| 版本 | V2.2 |
| 日期 | 2026-12-23 |
| 状态 | 草案（V2.2 下线多 Agent 任务包与审批回调，待评审） |
| 作者 | spec-pm（产品经理子智能体） |
| 适用仓库 | `echannel-agent`（JDK 21 + Spring Boot 4.0.8，Maven 多模块 + Vue 3 前端） |
| 事实基线 | git HEAD `0559e82`（「功能优化：新增对话提交需求、项目」）；工作区含未提交变更（见 §10.3） |
| 主要来源 | `README.md`、`docs/ARCHITECTURE.md`、`docs/需求平台管理-功能需求文档.md`（RDMP-FRD-001 V1.4）、`docs/rdmp-deliverables/`（1~14 号交付文档）、`scripts/`、各模块源码（`echannel-agent-common` / `echannel-agent-core` / `echannel-agent-app` / `echannel-agent-runtime` / `echannel-agent-rdmp` / `echannel-agent-graph` / `echannel-agent-gateway`）、`openspec/specs/`（行为规格，仅作现状对照）、`openspec/changes/` |

> **模块口径时效提示（2026-12-28，变更 `consolidate-modules-and-unify-dto` 之后）**：本文件正文形成于 V2.2（2026-12-23），其中的模块名与源码行号均为当时快照。自 2026-12-28 起模块与包路径已调整：`echannel-agent-config` 退役并入新建的 `echannel-agent-common`（`com.nxch.agent.common.*`，含配置资源、`LogMasker`/`MaskingMessageConverter`、统一 `ApiResponse`/`PageResult`、唯一 `TraceContext`）；`echannel-agent-model`（`com.nxch.agent.model.*`）与 `echannel-agent-tools` 并入 `echannel-agent-core`（分别改为 `com.nxch.agent.core.model.*`、`com.nxch.agent.core.tool.impl.*`）；前后端交互类型归位到各模块 `dto` 包。模块总数 9→7，现行依赖方向见 `docs/ARCHITECTURE.md` §1/§2。本节以下路径与行号未逐条重写，引用前请以现仓库实际路径为准。本提示之前的正文内容不因此失效。

> **路径普查说明（2026-12-29，变更 `audit-spec-doc-paths`）**：本文件（连同 `README.md`、`docs/ARCHITECTURE.md`）的反引号路径引用已按当时代码做全量普查，逐条判定与处置见 `openspec/changes/archive/2026-12-29-audit-spec-doc-paths/path-audit.md`；仍保留的行号引用以该清单标注的基线提交为准，代码变动后行号可能漂移，以路径为准。

> **单体口径提示（2026-12-30，变更 `convert-to-modular-monolith` / `monolith v1.0`）**：项目已改造为**模块化单体**：`echannel-agent-app` 为聚合组装根，唯一可执行包 `echannel-agent-app/target/echannel-agent.jar` 单进程监听 `8080`；`/api/agent/**`、`/api/rdmp/**`、`/api/graph/**`、`/api/runtime/**` 旧前缀由进程内入口过滤链分发（StripPrefix 等价、限流与路由日志同原网关口径）；模块间默认进程内调用（`agent.monolith.inprocess=true`，置 `false` 回退 HTTP 需独立服务）。各模块独立启动入口与端口（`gateway 8080 / app 8081 / runtime 8082 / rdmp 8084 / graph 8085`）仅保留为回退形态。本提示之后正文中仍保留的「五进程/多进程/跨进程 HTTP/A2A 直连根路径」等表述属于 V3.0 及更早快照，现行拓扑、端口、路由与验收以本提示、`README.md` 与 `docs/ARCHITECTURE.md` 为准；接口/业务语义未变，不以历史端口描述作为现行验收依据。

**修订记录**

| 版本 | 日期 | 变更 |
|---|---|---|
| V1.0 | 2026-12-22 | 初稿：基于项目现状与近期已确认决策（内网演示定位、模型通道、验证基线）编写 |
| V2.0 | 2026-12-23 | ① 新增 §7「多轮思考与问答需求」：现状痛点分析、基于 AgentScope 的多轮思考（思考-行动-观察/澄清追问/分步推理/会话记忆）交互流程、状态机、接口与数据契约、AgentScope 实现约束、FR-QA 需求清单与可验证验收标准；② 新增 §8「友好度优化要求」：禁用内部术语、友好文案映射、引导与澄清、步骤与结论结构化、异常/降级/脱敏提示、前端展示与 AC 验收；③ 新增 §2.2 平台定位与边界、§14 与既有文档对应关系、附录 A 平台定位校准记录；④ 删除原 §6.5 协作治理（FR-CO-01~05）及原 §2.3/§4.1/§8.1 等与「电子渠道 Agent 能力底座（内网演示）」定位不符的 AI 协作治理、P3 协作框架、任务卡/门禁/OpenSpec 流程类描述；⑤ 按当前代码事实校正视图与工具现状：网关只读视图与项目管理能力先后下线（前端四视图、注册工具 5 个、对话 3 工具），Agent 限流与前端超时已实现、对话记忆/有界循环已提交（commit `0559e82`），`remove-project-management` 已实施完成（工作区待提交，详见 §10.3），并统一 newland 端点为 ``。 |
| V2.1 | 2026-12-23 | 按 `openspec/changes/model-truncation-empty-reply` 同步模型通道输出完整性口径：§5.2/§5.3 补 `agent.model.max-tokens`（newland 4096）、`retry-max-tokens`（8192）、`retry-budget-ms`（90000）、`agent.dialogue.timeout-seconds`（180，收敛 [30,600]）；§8.1 文案映射补「回答被截断」与改写后的兜底句（废弃「请稍后重试或换个说法」）；§10 成本与限制补截断重试与整轮超时；Q-07 标注部分解决（对话整轮超时已统一，其余通道待统一） |
| V2.2 | 2026-12-23 | 按 `openspec/changes/remove-p3-task-package` 下线多 Agent 任务包与审批回调：① §3 能力清单删除「任务包可回放/可判分」与「需求→任务」链路；② §6.1 删除 FR-AG-08（任务包执行与判分）、FR-RD-06（审批回调），FR-RD-08 历史动作去 `CALLBACK`；③ §5.1 删除 `AGENT_APP_BASE_URL`；④ §4 演示主线、架构图、模块表与 §10 现状对照/验证基线同步为「任务执行入口 404」；⑤ §11 风险与后续计划移除回调/任务包条目；⑥ §14 与附录 A 标注 `docs/P3-协作框架执行方案.md` 已删除 |
| V3.0 | 2026-12-29 | 按当前代码事实校正视图与工具口径（关联归档变更 `remove-legacy-inmemory-approval`、`add-ops-console-view`）：① 视图由「对话/状态/需求/字典」更正为「需求/字典/流程/运维台」，对话改为右下浮动抽屉，默认视图为需求管理，顶栏任一时刻只显示另外三个入口（品牌 + 至多三个文字按钮）；② §5.1 演示路径第 5 步由「状态与审批」改为「运维台核对」，并注明内存态「待审批」链路已下线；③ 注册工具 5 → 6（新增 `rdmp_requirement_reject`，只读 3 / 写操作 3），对话式 RDMP 工具 3 → 4；④ FR-WEB-04 由 `StatusPanel` 状态视图改为 `StatusView` 运维台，数据取 `/api/v1/admin/health/summary` 与 `/api/v1/admin/tools`，失败时如实提示不造数；⑤ §3.2/§4.1/§5.1/§9/§10.1 同步上述事实；附录 A 与 §10.3 的历史校准记录保持原文（记录当时结论，不回改） |

---

## 2. 背景与目标

### 2.1 背景

`echannel-agent` 是**电子渠道 Agent 能力底座**，把「模型调用 + 工具调用 + 数据守门 + 会话 + 审批」封装为统一 HTTP 能力；`echannel-agent-rdmp` 是独立运行的需求平台管理（RDMP），支撑需求全生命周期；`echannel-agent-gateway` 是统一后端出口。前端 `echannel-agent-web` 以统一 shell 把 Agent 控制台与 RDMP 业务视图组合到一起。

当前对话问答链路已从「单轮直出」演进到「RDMP 对话工具有限循环」，但仍存在明显体验与能力缺口（详见 §7.1）：普通问答缺乏多轮思考与上下文、澄清与错误回复生硬且暴露内部术语、用户等待过程无阶段反馈。本期在既有底座能力之上，**基于 AgentScope 实现面向用户问题的多轮思考与问答**，让助手先理解、必要时澄清、分步思考与行动、结构化收口，并给出友好可读的提示。

### 2.2 平台定位与边界

**产品定位（唯一口径）**：电子渠道 Agent 能力底座（内网演示）。

| 维度 | 定位说明 |
|---|---|
| 是什么 | 面向内网演示的 Agent 能力底座：模型调用、工具调用、出网守门与脱敏、会话、审批、需求流程管理（RDMP）、统一网关与前端控制台 |
| 演示目标 | 在单机内网演示「Agent 底座 + 需求平台 + 统一网关 + 前端控制台」的端到端能力，并展示多轮思考问答与安全守门 |
| 不是什么 | 不是 AI 研发协作治理平台，不是工程门禁/任务卡/看板系统，不是项目立项或可行性评审文档，不是 OpenSpec 变更管理产品，不是对外宣传材料，不是生产系统或外部 SaaS |
| 用户视角 | 面向演示操作者、演示观众与平台使用者；所有面向用户的提示词、回复与界面文案均以「电子渠道 Agent 能力底座演示助手」身份表述，能力范围覆盖平台能力问答、RDMP 需求查询与授权写操作、只读工具演示，**不得**收窄为单一排障助手，也不得出现内部开发流程术语（见 §8.1） |
| 工程资料 | `docs/AI协作治理框架-实施方案.md`、`docs/需求平台管理_可行性审核报告.md`、`docs/项目运行测试方案.md`、`.ai-collab/`、`openspec/` 属于研发过程/工程协作资料，**不作为本产品的能力需求与验收对象**（处置建议见附录 A）；原 `docs/P3-协作框架执行方案.md` 已随任务包能力下线删除 |

**演示边界（沿用并保持）**：

- **已明确不做鉴权**：身份使用请求头 `X-User-Id` 软约束，操作留痕；`reviewer` 审批人校验（错误码 1008）只是防误操作的**软约束**，不是安全边界。
- **仅限内网**：网关与 rdmp 的 CORS 均全放行（且 `allowCredentials(true)`），禁止公网暴露。
- **两种演示模式**：
  - 离线 `local`：Mock 模型 + 内存会话，零外部依赖；`scripts/demo-up.ps1` / `demo-up.sh` 默认以此启动。
  - 内部模型 `newland`：真实对话，需环境变量 `NEWLAND_AUTH_TOKEN`；`echannel-agent-app/src/main/resources/application.yml:13-14` 默认 `profiles.active: newland`（无参启动走内部模型）。
- **已实测 newland 可正常对话**：`model/ping` 返回 `newland-coding`、经网关 `/api/agent/api/v1/chat` 两轮同会话成功、前端对话返回真实模型输出（见 §10.2）。
- **工具调用硬依赖真实模型通道**：默认 `mock` 通道不产出工具规划 JSON，工具调用需真实模型通道（`newland`/`dashscope`/`ollama`/`agnes`）。

### 2.3 演示目标（要证明什么）

1. **Agent 底座可闭环**：对话 → 出网守门（L1/L2 分级、脱敏、体积上限）→ 模型通道 → 审计（只记哈希与元数据），L2 拦截与异常可降级且不泄露原文。
2. **多轮思考与问答友好可用（本期重点）**：基于 AgentScope 的「思考-行动-观察」循环、会话记忆、澄清追问、分步进度/步骤展示、结构化结论与友好提示；普通问答与工具任务问答统一入口，输出不再生硬或暴露内部术语（见 §7、§8）。
3. **需求全生命周期线上化**：需求编号当日自增、分页过滤、详情字典翻译、字段级 diff + 乐观锁、8 状态机流转、评论、历史、统计、字典管理、错误码 1001-1010（1003/1004 已退役；口径为全局需求，无项目维度）。
4. **需求与 Agent 打通**：对话式需求管理（3 个 RDMP 对话工具：创建/查询/审批需求，必经大模型整理 JSON，WRITE 默认拒绝、需显式授权）；审批为纯平台内流转，不触发外部调用。
5. **统一出口与可观测**：前端只面对网关 :8080；网关 yml 路由（只读）、StripPrefix=2、服务端探活（探活实现与 `/api/v1/gateway/health` 健康聚合已随 `slim-code-30` 下线，现以各服务 `/actuator/health` 为准）、Trace/User 头透传、`/api/agent/**` 令牌桶限流（已实现）、前端统一超时与错误提示（已实现）。

> 说明：V1.0 中的「AI 协作治理可落地（.ai-collab 四角色/档位/门禁/任务四件套、OpenSpec 变更流程）」不属产品能力，V2.0 已移出演示目标（见附录 A）。

### 2.4 演示成功标准（摘要，可验证）

- 通过 `scripts/demo-up.ps1 -WithWeb`（或 `scripts/demo-up.sh up local --web`）启动后，前端 `:5173` 与模块化单体入口 `:8080` 可达；经 `:8080` 的 `/api/agent/**`、`/api/rdmp/**`、`/api/graph/**`、`/api/runtime/**` 旧前缀均可在同一进程内访问（独立回退端口 `:8081`/`:8082`/`:8084`/`:8085` 仅在单模块独立启动时使用）。
- `scripts/e2e-smoke.ps1`（app 8 段，第 8 段为「任务执行入口已下线」404 断言）全通过；`scripts/smoke-rdmp.sh` 26/26 通过（含项目接口 404/1001 断言）。
- 经网关端到端 25 项断言通过（历史基线，含需求主链与工具调用）；浏览器全视图走查通过且控制台 0 error。
- `newland` 模式：`GET /api/v1/admin/model/ping` 返回 `newland-coding`；经网关 `/api/agent/api/v1/chat` 两轮同会话成功；前端对话返回真实模型的结构化输出。
- **多轮问答体验（V2.0 新增）**：同一会话连续 3 轮指代问答保持上下文；缺字段时返回友好澄清且保留已收集信息；`steps` 体现多轮思考/执行步骤；WRITE 未授权被明确提示且不写入；降级/脱敏/超时/429 均有友好中文提示（验收标准见 §8.6）。
- 演示数据可重置：DROP `rdmpdb` 后重跑 `scripts/mysql/01_schema.sql`、`02_dict_init.sql`、`03_dict_item_version.sql`、`04_requirement_project_id_nullable.sql`（03/04 幂等）。

---

## 3. 用户与使用场景

### 3.1 用户角色

| 角色 | 说明 | 主要操作 | 身份与约束 |
|---|---|---|---|
| 演示观众 | 观看内网演示，关注端到端闭环、多轮问答体验与守门效果 | 不直接操作 | — |
| 演示操作者 / 讲解者 | 在控制台完成全流程演示，可切换当前用户模拟不同角色 | 对话、状态查看、需求/字典视图操作 | 无鉴权；`X-User-Id` 可任意设置（前端需求页写入 `localStorage['rdmp.userId']`） |
| 对话用户（演示提问者） | 在对话视图用自然语言提问、回答澄清、按需授权写操作 | 提问、补充信息、确认澄清、查看步骤与结论 | 无鉴权；Agent 控制台请求固定 `X-User-Id: web-console` |
| 需求提出人（reporter） | 提出需求 | 创建需求、评论、查询 | 创建时 `reporter` 取 `X-User-Id` |
| 需求负责人（owner） | 承接需求 | 编辑、推进状态流转、评论 | 无额外约束（软约束） |
| 审批人（reviewer） | 评审通过/打回 | `approve` / `reject`、评论 | 软约束 1008：`reviewer` 非空须等于 `X-User-Id`；为空须 `X-User-Id != reporter` |
| 字典维护人 | 枚举配置维护 | 字典项增删改、启停 | 无额外约束（软约束） |
| 平台运维 / 开发者 | 本机或内网交付与排障 | 建库、启动脚本、模型 token、跑冒烟、查日志 | 环境变量与脚本权限 |
| 自动化调用方 | curl / 脚本 / 前端 | 经网关调用 Agent / RDMP HTTP 接口 | `X-User-Id` 缺省 `anonymous` |

### 3.2 典型演示路径（主路径）

1. **建库与启动**：执行 MySQL 脚本（01/02/03/04）；`scripts/demo-up.ps1 -WithWeb`（默认 `local`）或 `-Profile newland`；确认网关健康聚合两目标 UP。
2. **对话与多轮问答（重点）**：
   - 普通问答：输入「你能做什么？」→ 返回平台能力范围说明与引导示例（不出现排障助手定位或内部术语）。
   - 多轮追问：输入不完整请求（如「帮我建一条需求」）→ 助手给出友好澄清（说明缺少「标题」并给示例）→ 用户补充后继续；已收集内容不丢失。
   - 多轮思考与工具：同一会话输入「查询需求」→ 展示理解/规划/行动/观察步骤 → 返回结构化结论与依据；再输入「只看高优先级」或「第一条的详情」验证指代与上下文。
   - 守门与降级：输入含手机号/`secret_key=...` 的内容，验证脱敏（`138****5678`）与 L2 拦截（`degraded=true` + 友好提示，不泄露原文）。
3. **需求主链**：新建需求（`REQ-YYYYMMDD-XXXX`，DRAFT）→ 提交评审（REVIEWING）→ 切换为 `reviewer` 审批通过（SCHEDULED，仅本地流转）→ 启动开发 → 验收通过（写 `acceptDate`）→ 关闭（CLOSED/归档）。查看字段编辑 diff、评论、历史时间线、统计卡片。
4. **字典**：查看字典类型 → 修改 label/color（历史语义不变）→ 删除被引用项被拒（1009）→ 启停。
5. **运维台核对**：运维台查看运行摘要与工具清单（6 个工具，只读/写操作标签各 3 个），确认页面与后端一致；需求审批在需求视图的详情抽屉内完成（内存态「待审批」链路已随 `remove-legacy-inmemory-approval` 下线）。
6. **可选增强**：对话式 RDMP 工具调用（必经大模型整理 JSON，当前 4 工具：需求 create/query/approve/reject；另有 2 个只读演示工具 `read_config_snapshot` / `summarize_log`；只读默认放行，3 个 WRITE 工具需 `allowedTools` 显式授权；需配置真实模型通道）。

> 说明：V1.0 的「网关只读视图」已随 `remove-gateway-view-agent-rate-limit` 变更移除（前端当前为需求/字典/流程/运维台四视图，对话改为右下浮动抽屉，`echannel-agent-web/src/App.vue`），不再作为演示路径。

### 3.3 关键用户故事（示例）

- 作为演示操作者，我希望用一条命令启动网关、app、rdmp 与前端，以便在单机内网快速演示。
- 作为对话用户，我希望输入不完整的问题时，助手先用友好语言追问缺少的关键信息，并记住我已经说过的内容，而不是直接回复「无法判断意图」或模板化提示。
- 作为对话用户，我希望同一会话内可以自然指代上一轮内容（「只看高优先级」「第一条的详情」），不必重复描述。
- 作为演示观众，我希望看到助手分步展示理解、规划、执行与观察结果，最终给出清晰结论、依据与下一步建议。
- 作为对话用户，我希望询问平台能做什么、怎么用时得到自然友好的回答，而不是排障专用的示例或被内部术语打断。
- 作为安全讲解者，我希望密钥类输入在出网前被拦截、手机号等敏感信息被脱敏，并在界面看到易懂的脱敏/拦截提示，审计只记录哈希与元数据。
- 作为审批人，我希望非审批人执行审批时被 1008 拒绝且需求状态不变。
- 作为字典维护人，我希望修改字典 label 后历史记录中的枚举语义不变。

---

## 4. 范围

### 4.1 In Scope

- 内网单机演示部署与启停脚本（`scripts/demo-up.ps1` / `scripts/demo-up.sh` 默认启动模块化单体单进程、`scripts/mysql/*`）。
- **Agent**：对话（守门/脱敏/L2 拦截/审计日志/会话）、**基于 AgentScope 的多轮思考与问答（本期新增，§7）**、友好度优化（§8）、运行摘要、工具清单、模型通道（mock / dashscope / ollama / agnes / newland；以 `local` 与 `newland` 演示为主）、对话式 RDMP 工具（当前 4 个：需求 create/query/approve/reject，另有 2 个只读演示工具，工具调用必经大模型整理 JSON，WRITE 默认拒绝、显式授权）。
- **RDMP**：需求编号、分页/详情、编辑 diff + 乐观锁、8 状态机流转、评论、历史、统计、字典、错误码、自有 MySQL；`t_req_project` 为历史遗留表（保留列与数据，无读写路径）。
- **网关**：模块化单体由 `app` 进程内入口过滤链等价提供 yml 路由与 StripPrefix、Trace/User 头透传、`/api/agent/**` 等三前缀令牌桶限流（`MonolithEntryFilter`）及路由日志；独立 `echannel-agent-gateway` 作为回退形态保留原路由与限流实现。`/routes`、`/health/{id}` 与健康聚合 `/api/v1/gateway/health` 均已下线（后者随 `slim-code-30`），现以单体/各服务 `/actuator/health` 为准。
- **前端控制台**：四视图（需求/字典/流程/运维台，对话为右下浮动抽屉；网关只读视图已移除）、统一请求出口（默认 60s 超时、chat 180s、429 提示）、Element Plus、无路由库/无 pinia。
- **验证基线**：`scripts/e2e-smoke.ps1`、`scripts/smoke-rdmp.sh`、`docs/rdmp-deliverables/`（1~14 号交付文档）、浏览器与 UAT 测试报告；V2.0 新增多轮问答验收用例（见 §8.6）。

> 以下不属于产品需求，不在本期范围内：`.ai-collab` 协作治理框架、四角色/档位/门禁/任务四件套、OpenSpec 变更流程、可行性审核/执行方案/测试方案类工程文档本身（仅作参考资料索引，见 §14 与附录 A）。

### 4.2 Out of Scope（本期明确不做）

- 鉴权、登录、RBAC、多租户、组织架构；`X-User-Id` 真校验（仅软约束）。
- 公网暴露与生产级安全加固；收紧 CORS（当前全放行 + `allowCredentials(true)`）。
- 审批落库、消息通知。
- 审计落库、脱敏可逆映射表；保存/展示模型私有思维链原文。
- **跨会话长期记忆/向量检索**、多 Agent 市场、AgentScope 集群/分布式调度。
- **SSE 流式输出**（列为 P1 可选；本期 P0 以同步响应返回 `steps` + 前端阶段展示验收，见 Q-02）；多模态输入（图片/语音）与附件解析。
- 多 Agent 编排能力（原任务包执行/判分已下线，见 `openspec/changes/remove-p3-task-package`）。
- 需求/评论删除接口（P2 延后）；优先级分布（F02）、评论删除（D03）；需求创建幂等键。
- 可配置工作流引擎（状态机硬编码；字典只提供展示文案与颜色，不参与流转判定）。
- 网关高可用、分布式限流、注册中心（Nacos）、完整鉴权/熔断中间件、路由在线 CRUD/数据库持久化。
- Docker 全模块镜像（Dockerfile 仅覆盖 app）与 CI 流水线。
- 附件上传、@提醒、消息通知、字典独立 AUDIT 通道（Q6 本期不接）。

---

## 5. 系统拓扑与外部依赖

### 5.1 运行拓扑

```text
浏览器（前端控制台 :5173，Vue3 + Vite，/api 代理到单体 http://localhost:8080）
  |
  v
模块化单体 echannel-agent-app（:8080，唯一可执行包 echannel-agent.jar）
  |-- /api/rdmp/**   (StripPrefix=2 等价) --> 需求平台能力（同一进程） --MySQL--> rdmpdb（:3306）
  `-- /api/agent/**  (StripPrefix=2 等价) --> Agent 编排能力（同一进程） --守门--> 模型通道（newland 默认 / local Mock 等）
      /api/graph/**  (StripPrefix=2 等价) --> 需求审批 Graph 工作流能力（同一进程）
      /api/runtime/** (模块路径)          --> AgentScope 问答运行时协议能力（同一进程）
```

| 服务/进程 | 端口（单体 / 独立回退） | 说明 | 关键配置/入口 |
| --- | --- | --- | --- |
| 前端 `echannel-agent-web` | 5173 | Vue 3 + Vite + TS + Element Plus；顶栏四视图（需求/字典/流程/运维台，对话为右下浮动抽屉）；Vite proxy `/api` → 8080 | `echannel-agent-web/vite.config.ts`、`echannel-agent-web/src/App.vue` |
| 模块化单体 `echannel-agent-app` | **8080**（回退 8081） | 聚合 common/core/runtime/graph/rdmp/gateway 单进程运行：HTTP 接入、进程内入口过滤链（旧前缀分发/限流/路由日志）、对话/多轮问答/管理/对话式需求/工作流/需求平台；默认 profile `newland`，演示脚本默认 `local` | `echannel-agent-app/src/main/resources/application.yml`、`AgentApplication` |
| 独立回退网关 `echannel-agent-gateway` | 回退 8080 | 原 yml 路由 + StripPrefix=2 + Trace/User 透传 + Agent 路由限流（仅独立启动时使用） | `echannel-agent-gateway/src/main/resources/config/gateway-routes.yml` |
| 独立回退运行时 `echannel-agent-runtime` | 回退 8082 | AgentScope 问答运行时、A2A / AG-UI（单体中由 app 装配） | `echannel-agent-runtime/src/main/resources/config/runtime.yml` |
| 独立回退工作流 `echannel-agent-graph` | 回退 8085 | 需求审批工作流、A2A 端点（单体中由 app 装配） | `echannel-agent-graph/src/main/resources/config/graph.yml` |
| 独立回退需求平台 `echannel-agent-rdmp` | 回退 8084 | 需求/流转/评论/历史/统计/字典；自有 MySQL（单体中由 app 装配） | `echannel-agent-rdmp/src/main/resources/config/rdmp.yml` |
| MySQL 8 | 3306 | RDMP 自有库 `rdmpdb`（7 张表） | `scripts/mysql/01_schema.sql`、`02_dict_init.sql`、`03_dict_item_version.sql`、`04_requirement_project_id_nullable.sql` |

**路由与转发规则**（单体为进程内入口过滤链 `MonolithEntryFilter`，独立网关同原 yml 路由）：

- `/api/rdmp/**` → 去两段前缀（例：`/api/rdmp/api/v1/requirements` → `/api/v1/requirements`）。
- `/api/agent/**` → 去两段前缀（例：`/api/agent/api/v1/chat` → `/api/v1/chat`）。
- `/api/graph/**` → 去两段前缀（例：`/api/graph/api/v1/workflows/debug/diagram` → `/api/v1/workflows/debug/diagram`）；协议端点 `/api/graph/a2a`、`/api/graph/.well-known/agent-card.json` 重写到模块路径 `/graph/**`。
- `/api/runtime/**` → 重写到 `/runtime/**`（`/api/runtime/a2a`、`/api/runtime/.well-known/agent-card.json`、`/api/runtime/agui`）。
- 单体响应不出现重复 CORS 头（由 gateway 模块统一 CORS 配置负责）；`GuardedModelGateway` 是唯一模型出网口（Raw 模型通道不暴露为 `@Primary` Bean，`echannel-agent-core/src/main/java/com/nxch/agent/core/model/ModelGatewayConfig.java`）。

### 5.2 模型通道

| profile | 通道 | 端点 / 模型 | 鉴权 / 环境变量 | 会话 | 说明 |
|---|---|---|---|---|---|
| `newland`（`application.yml` 默认 active） | 内部模型（Anthropic Messages 协议） | `` / `newland-coding` | `NEWLAND_AUTH_TOKEN`（`Authorization: Bearer`）+ `anthropic-version: 2023-06-01` | memory（默认）；`prod` 切 Redis | connect 10s；读超时默认 `3000000ms`；输出上限 `agent.model.max-tokens: 4096`（该通道必先输出思维链，1024 会吃光预算导致正文为空）；截断后按 `agent.model.newland.retry-max-tokens: 8192` 重试一次，首次耗时超 `retry-budget-ms: 90000` 则不再重试；单轮整体超时 `agent.dialogue.timeout-seconds: 180`（收敛 `[30,600]`）。**已实测可正常对话（4096 实测 21~35s 完成）** |
| `local`（演示脚本默认） | Mock（离线、零外部依赖） | 本地模拟（无独立 yml，走 `application.yml` 的 `provider: mock`） | 无 | memory | 输出标注 `[MOCK]`；冒烟脱敏断言依赖其确定性输出；不产出工具调用 JSON |
| `agnes` | agnes（Anthropic Messages 协议） | `https://api.agnes-ai.cn/v1` / `agnes-3.0-flash` | `AGNES_API_KEY`（`x-api-key`） | memory | 客户端裸 RestClient，无显式超时 |
| `prod` | DashScope + Redis 会话 | `https://dashscope.aliyuncs.com/compatible-mode/v1` / `qwen-plus` | `DASHSCOPE_API_KEY` + Redis | redis | 客户端裸 RestClient，无显式超时 |
| —（无独立 yml） | Ollama | `http://localhost:11434` / `qwen2.5:7b` | 无；`--agent.model.provider=ollama` | memory | 客户端裸 RestClient，无显式超时 |

> 说明：`application.yml:13-14` 存在 `spring.profiles.active: newland` 与 `agent.model.provider: mock`；`application-newland.yml:4-7` 将 `provider` 覆盖为 `newland`。因此无参启动走 `newland`；`scripts/demo-up.*` 默认传 `--spring.profiles.active=local` 走 Mock + 内存会话。

### 5.3 环境变量与关键配置

| 变量 / 配置 | 默认 | 用途 | 位置 |
|---|---|---|---|
| `NEWLAND_AUTH_TOKEN` | 空（必填才可调用） | 内部模型 Bearer 鉴权 | `echannel-agent-app/src/main/resources/application.yml`、`application-newland.yml` |
| `NEWLAND_BASE_URL` / `NEWLAND_MODEL` / `NEWLAND_TIMEOUT_MS` | `` / `newland-coding` / `3000000` | newland 覆盖项 | 同上 |
| `agent.model.max-tokens` / `agent.model.newland.retry-max-tokens` / `agent.model.newland.retry-budget-ms` | `1024`（代码缺省）/ `8192` / `90000`；`application-newland.yml` 覆盖 `max-tokens: 4096` | 单次输出上限、截断重试上限、重试时间预算；改后需重启 | `AgentProperties.java`、`NewlandRawModelGateway.java`、`application-newland.yml` |
| `agent.dialogue.timeout-seconds` | `180`（收敛 `[30,600]`） | 单轮对话整体超时；思维链通道单次即 20~70s，写死 90s 会误判成「模型服务不可用」 | `AgentProperties.Dialogue`、`AgentScopeDialogueRuntime.java`、`application-newland.yml` |
| `RDMP_DB_URL` / `RDMP_DB_USER` / `RDMP_DB_PASSWORD` | `jdbc:mysql://localhost:3306/rdmpdb?...` / `root` / `123456` | rdmp 数据源（联调环境覆盖） | `echannel-agent-common/src/main/resources/config/datasource.yml` |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | `127.0.0.1` / `6379` / 空 | app Redis（prod 会话） | `echannel-agent-common/src/main/resources/config/redis.yml` |
| `AGENT_BASE` | `http://localhost:8080/api/agent` | 冒烟脚本目标地址（旧前缀入口） | `scripts/e2e-smoke.sh/.ps1` |
| `VITE_API_BASE` / `VITE_GATEWAY_URL` | `/api/agent/api/v1` / 空（同源相对路径） | 前端出口配置 | `echannel-agent-web/.env.development`、`echannel-agent-web/src/gateway/config.ts` |
| `agent.guard.default-class` / `agent.guard.max-payload-bytes` | `L1` / `32768` | 守门分级与出网体积上限 | `echannel-agent-app/src/main/resources/application.yml`（33-35 行） |
| `agent.session.store` / `agent.session.ttl-minutes` | `memory` / `120` | 会话存储与 TTL | 同上 `:56-58` |
| `agent.dialogue.history-rounds` | `10` | 对话规划注入模型的最近会话消息条数 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/config/AgentProperties.java`（原标注 274-285 行已越界，该文件现 120 行） |
| `agent.rdmp.*` | `http://localhost:8084`，connect 1000ms / read 3000ms | 回退 HTTP 时 app 调 RDMP 的超时；单体默认进程内实现不使用 | `echannel-agent-app/src/main/resources/application.yml`、`RdmpProperties.java` |
| `agent.approval.timeout-minutes` | `10` | 审批超时默认拒绝 | `application.yml:59-60` |
| ~~`gateway.health.interval-ms` / `gateway.health.timeout-ms`~~ | ~~`30000` / `2000`~~ | 原网关探活周期与超时（已随 `slim-code-30` 下线，`echannel-agent-gateway/src/main/resources/application.yml` 已无 `gateway.health.*` 键） | — |
| `gateway.rate-limit.capacity` / `gateway.rate-limit.refill-per-second` | `10` / `5` | 三前缀共用令牌桶（单体入口过滤链与独立网关共用配置） | `echannel-agent-gateway/src/main/resources/config/gateway.yml`（单体由 app 导入） |

> V2.0 新增能力所需配置（`agent.runtime.type` 等，待实施，见 §7.6）：需在实施时加入 `AgentProperties` 与 `application.yml`，默认值与开关策略待确认（Q-06）。

### 5.4 存储与数据

- **RDMP 自有 MySQL** 库 `rdmpdb`，7 张表：`t_req_project`、`t_req_requirement`、`t_req_comment`、`t_req_history`、`t_req_code_seq`、`t_sys_dict_type`、`t_sys_dict_item`；需求/评论为逻辑删除（实体 `@Column(isLogicDelete = true)`，查询自动过滤），历史表追加型无删除列，字典项物理删除且受引用校验；时间口径 `Asia/Shanghai`、`DATETIME(3)`；`t_req_project` 为历史遗留表（保留列与数据，应用无读写路径）。
- **前端身份**：`localStorage['rdmp.userId']`（默认 `anonymous`）；Agent 控制台请求固定 `X-User-Id: web-console`（`echannel-agent-web/src/api/client.ts:20-27`）。
- **会话**：`SessionData` 只保存对话摘要与元数据，不保存模型原始出入参（`SessionData.java:9-18`）；app 默认内存（重启丢失，保留最近 20 条，TTL 120 分钟：`InMemorySessionStore.java:40-43`）；`prod` profile 用 Redis（`RedisSessionStore.java:54-62`，超 64KB 裁剪到 10 条，编码 v2 兼容 v1）；对话槽位存于 `SessionData.attributes` 的 `dialogueSlots` 键（`DialogueSlots.java:25`）。
- **网关探活结果、Agent 审批单**：均在内存，重启丢失。
- **V2.0 多轮问答状态（规划）**：会话内思考状态/待澄清问题/步骤摘要将持久化到 `SessionData.attributes`（建议键 `qaState`，或合并入 `dialogueSlots` 的升级 schema）；只存面向用户的摘要与结构化槽位，**不存模型私有思维链原文**（见 §7.4、§7.6）。

---

## 6. 现有功能需求清单

编号规则：`FR-<域>-<两位序号>`（AG=Agent、RD=RDMP、GW=网关、WEB=前端控制台）。优先级：P0 演示必须 / P1 增强或已实现的可选展示 / P2 后续或已下线。**V2.0 新增的问答需求统一编号为 `FR-QA-xx`，见 §7.7；协作治理（原 FR-CO）已删除。**

### 6.1 Agent（FR-AG）

| 编号 | 需求 | 优先级 | 简述 | 验收要点 |
|---|---|---|---|---|
| FR-AG-01 | 对话入口 | P0 | `POST /api/v1/chat`（经网关 `/api/agent/api/v1/chat`）；按 `sessionId` 保存会话；请求字段 `sessionId`（必填）、`input`（必填，≤20000）、`allowedTools`、`maxRounds`（`ChatRequest.java:8-22`）；当前由 `@Primary` 的 `AgentScopeDialogueRuntime` 处理（`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AgentScopeDialogueRuntime.java`）；返回 `text/evidence/confidence/actions/usage/degraded/degradeReason`，并按 §7.5 增加可选 `status/steps/clarification` | 发送问题返回 200 且 `code=0`；响应含回复与置信度/证据/token；前端对话视图可见回复；新增字段对旧客户端向后兼容 |
| FR-AG-02 | 出网守门与脱敏 | P0 | `GuardedModelGateway` 逐条守门：L2 命中拒绝出网；L1 脱敏（手机号/证件/银行卡/JWT/AK/内网 IP/邮箱/私钥/Bearer）；超 32768 字节拒绝；任一消息被拒整体拒绝（`GuardedModelGateway.java:29-54`、`DefaultDataClassifier.java:18-24`、`DefaultMasker.java:23-62`） | 含 `13812345678` 的输入响应出现 `138****5678`；含 `secret_key=...` 的输入 `degraded=true` 且密钥不出网；`local` 下 `/api/v1/admin/model/ping` 返回 `model=mock` |
| FR-AG-03 | 审计 | P0 | `Slf4jAuditLogger` 向 `AUDIT` logger 记录 ALLOW / REJECT / ERROR，只记哈希与元数据，不记原文 | 日志出现 `AUDIT` 记录；L2 拦截产生 REJECT；日志不含原始手机号/密钥 |
| FR-AG-04 | 会话管理 | P0 | `memory` / `redis` 两种 `SessionStore`；默认内存、TTL 120 分钟、保留最近 20 条；对话消息追加并保存；Redis v2 编码兼容 v1；槽位存 `attributes` | `local` 下重启后会话丢失；同 `sessionId` 两轮请求成功；Redis v1 旧数据可读 |
| FR-AG-05 | 运行摘要 / 连通性 / 健康 | P0 | `GET /api/v1/admin/health/summary`、`GET /api/v1/admin/model/ping`、`GET /actuator/health` | summary 含 `env/modelProvider/sessionStore/toolCount/guardDefaultClass`；ping 返回 `model` 与 `latencyMs`；health 为 UP |
| FR-AG-06 | 工具清单与权限 | P0 | `GET /api/v1/admin/tools` 返回已注册工具（名称/权限/超时/结果上限/描述）；**当前 6 个**：`read_config_snapshot`、`summarize_log`（只读演示），`rdmp_requirement_query`（READ_ONLY），`rdmp_requirement_create`、`rdmp_requirement_approve`、`rdmp_requirement_reject`（WRITE）；`ToolRegistry` 默认拒绝未注册工具 | 工具清单返回 6 项且权限标签正确（只读 3、写操作 3）；`read_config_snapshot` / `summarize_log` 为只读演示实现；工具名 snake_case、重复注册启动失败 |
| FR-AG-09 | 模型通道与 profile | P0 | 支持 `mock/dashscope/ollama/agnes/newland`；默认 active `newland`，演示离线 `local`；密钥走环境变量；Raw 通道不暴露为 `@Primary`，出网统一经守门 | `local` 下 ping 为 mock 且冒烟通过；`newland` 下 ping 返回 `newland-coding`、经网关 `/api/agent/api/v1/chat` 两轮同会话成功、前端显示真实模型结构化输出；缺 token 时给出明确错误/降级 |
| FR-AG-10 | 对话式 RDMP 工具调用 | P1 | `AgentScopeDialogueRuntime`（@Primary，基于 `ReActAgent`）所有工具意图必经模型输出的结构化 JSON（4 工具目录：需求 create/query/approve/reject），工具统一由 `AuthorizingAgentTool` 授权，移除确定性路由旁路；`rdmp_requirement_query` 只读默认放行，3 个 WRITE 工具须在请求体 `allowedTools` 显式列出（默认拒绝）；强类型参数绑定、上游失败降级不伪造成功；`reporter/operator` 取 `X-User-Id`；`mock` 通道不产出 JSON 时降级 | 对话输入经模型输出 `{"tool":...,"arguments":{...}}` 后执行且 `evidence.source` 为对应工具；未带 `allowedTools` 的 3 个 WRITE 工具均被拒且不写入；带授权的请求可创建/审批/驳回需求（行为规格见 `openspec/specs/rdmp-dialogue-tool-calling/spec.md`） |
| FR-AG-11 | 对话记忆、字段推导与有界循环 | P1 | RDMP 对话运行时读取同会话最近 N 条消息（`agent.dialogue.history-rounds`，默认 10）与槽位快照，由 `ReActAgent` 循环收敛，`maxIters` 受 `maxRounds` 限制且不超过 16；工具实际入参回写槽位，业务字段缺失时只追问 `ToolFieldPolicy` 声明的必填项；回复展示已记下的信息与可读步骤摘要（不再出现「思考轮次」「终止原因」），`usage` 为各轮真实调用之和；Redis 会话升级 v2 编码并兼容 v1（行为规格见 `openspec/specs/agent-dialogue-memory-reasoning/spec.md`） | 同一会话先说「标题：登录失败重试」再说「就按刚才的标题创建」，第二轮直接产出创建调用且单轮规划完成；缺标题时澄清明确列出 `title`；未授权 WRITE 仍被拒；三轮复现场景集成测试通过 |

> 已知边界（V2.2 现状）：`DefaultAgentRuntime` 为单轮占位（固定 SYSTEM_PROMPT、`Confidence` 固定 `MEDIUM`、未把历史会话消息传入模型，`DefaultAgentRuntime.java:17-69`）；旧 `RequirementDialogueRuntime` 的模板澄清与体验问题已由 `agentscope-qa-runtime` 换成 `ReActAgent` 运行时（见 §7.1）；所有工具调用仍必经模型（无确定性旁路）。**多轮思考问答的增量需求见 §7.7（FR-QA-01~12）。** 详见 §10.4。

### 6.2 RDMP（FR-RD）

> 注：项目管理能力已随 `openspec/changes/remove-project-management` 整体下线：项目接口（U01-U04）返回 HTTP 404 + `code=1001`，项目工具与前端项目视图移除，`PROJECT_STATUS` 字典下线，需求侧不再有项目维度（遗留 `projectId` 参数被忽略）；下表为下线后的口径。

| 编号 | 需求 | 优先级 | 简述 | 验收要点 |
|---|---|---|---|---|
| FR-RD-02 | 需求创建与编号 | P0 | U05 创建 DRAFT 需求；编号 `REQ-YYYYMMDD-XXXX` 按 Asia/Shanghai 当日自增（跨天重置，DB 表 `t_req_code_seq`，跳号可接受、唯一键兜底）；校验字典 code；写 CREATE 历史；`reporter` 取 `X-User-Id`；无幂等键。创建链路无项目字段（`RequirementService.create`），遗留 `projectId` 参数被忽略 | 编号匹配 `^REQ-\d{8}-\d{4}$`；重复提交产生两条（已知限制）；请求体不含 `projectId` 也可创建成功；类型/优先级非法返回 1006；新增后历史含 CREATE |
| FR-RD-03 | 需求查询与详情 | P0 | U06 多条件分页（`status/priority/type/keyword/page/size`，keyword 按 title 模糊，size≤100，id 倒序）；U07 详情返回全字段 + `version` + 类型/优先级/状态字典 `label/color`（停用/缺失回退 code）；遗留 `projectId` 参数被忽略 | 分页过滤结果正确、`size>100` 截断；详情含 version 与字典翻译；关键词按编码搜不到（当前仅 title，见 §10.4） |
| FR-RD-04 | 需求编辑 | P0 | U08 编辑字段；`version` 乐观锁（不一致 1005）；终态禁止编辑（1007）；仅变化字段写 UPDATE 历史（old/new，枚举存 code）；字典 code 校验 | 修改标题后历史新增 UPDATE diff；旧 version 提交返回 1005；CLOSED/CANCELLED 编辑返回 1007 |
| FR-RD-05 | 状态机流转 | P0 | U09 8 动作：`submit_review`(DRAFT→REVIEWING)、`approve`/`reject`(REVIEWING→SCHEDULED/REJECTED，仅审批人)、`rework`(REJECTED→DRAFT)、`start_dev`(SCHEDULED→DEVELOPING)、`accept`(DEVELOPING→ACCEPTED，写 `accept_date`)、`close`(ACCEPTED→CLOSED)、`cancel`(任一非终态→CANCELLED)；校验链 1001→1002 终态→1002 动作/起始态→1008 审批人→1005 乐观锁；同事务写 TRANSITION 历史；终态保护 | 主链完整推进且 version 递增、历史逐条增加；越权审批返回 1008 且状态不变；终态 cancel 返回 1002；同 version 并发一方 1005 |
| FR-RD-07 | 评论协作 | P0 | U10 发表/列表评论；内容必填且 ≤2000；作者取 `X-User-Id`；按时间正序；终态需求允许评论；同事务写 COMMENT 历史；评论不做脱敏 | 发表评论后列表即时更新、历史新增 COMMENT；终态需求评论成功；空内容返回 1006 |
| FR-RD-08 | 变更历史 | P0 | U11 按时间倒序返回；动作含 CREATE/UPDATE/TRANSITION/COMMENT（历史遗留 `CALLBACK` 记录保留可读，不再新增）；只增不删（无 deleted 列）；枚举字段存 code | 完成主链后历史条数 = CREATE + 5 次 TRANSITION（+评论）；历史界面展示 old→new、备注、操作人 |
| FR-RD-09 | 状态统计 | P0 | U12 全局返回 8 状态计数（含 0 值，不含逻辑删除需求）；不接受项目维度 | 统计卡片 8 状态随流转实时变化；`GET /api/v1/requirements/stats` 返回全局计数（遗留 `projectId` 参数被忽略） |
| FR-RD-10 | 字典管理 | P0 | O01 类型列表；O02 项查询（启用项 sort asc, id asc）；O03 新增（同类型 code 唯一 1010、每类型项数上限 200 超出 1006）；O04 编辑（label/sort/color/status/remark 可改、code 不可改、乐观锁 1005）；O05 删除（业务表/历史表引用扫描，命中 1009，否则物理删除）；内置 `REQ_TYPE`/`REQ_PRIORITY`/`REQ_STATUS_LABEL` 三类（`PROJECT_STATUS` 已下线） | 字典类型可见；改 label 后历史仍按 code 翻译新 label；删除被引用项返回 1009；重复 code 返回 1010；旧 version 编辑返回 1005；字典页新增/编辑弹层可用 |
| FR-RD-11 | 统一响应与错误码 | P0 | 响应 `{code,message,data,traceId}`；错误码 1001 不存在 / 1002 非法流转 / 1005 乐观锁冲突 / 1006 参数校验 / 1007 终态禁编辑 / 1008 非审批人 / 1009 字典项被引用 / 1010 字典 code 重复（1003 项目归档、1004 编码重复已退役，不再返回）；异常映射：1001→HTTP 404，其余业务码→HTTP 400，未预期→500 | 各错误码在对应场景返回且前端提示映射正确（`echannel-agent-web/src/rdmp/store.ts`）；接口响应带 traceId |
| FR-RD-12 | 数据初始化与逻辑删除 | P0 | 7 张表 DDL 可重复执行；字典初始化与幂等增量脚本；需求/评论逻辑删除自动过滤（`t_req_project` 遗留只读）；历史物理保留；`04_requirement_project_id_nullable.sql` 幂等迁移（`project_id` 改可空 + 清理 `PROJECT_STATUS` 字典） | 执行 `scripts/mysql/01_schema.sql`、`02_dict_init.sql`、`03_dict_item_version.sql`、`04_requirement_project_id_nullable.sql` 成功；`rdmpdb` 可 DROP 重建 |
| FR-RD-13 | 测试数据删除接口 | P2 | 需求/评论删除接口（当前无删除接口，测试数据留在演示库） | 后续迭代开放（Q5 已确认允许删除终态需求；当前不实现） |

### 6.3 网关（FR-GW）

| 编号 | 需求 | 优先级 | 简述 | 验收要点 |
|---|---|---|---|---|
| FR-GW-01 | 前缀路由与剥离 | P0 | yml 路由：`/api/rdmp/**`→8084、`/api/agent/**`→8081；`StripPrefix=2`；移除上游 CORS 响应头 | 经网关 `/api/rdmp/api/v1/requirements` 与 `/api/agent/api/v1/chat` 返回 200；未匹配前缀 404 |
| FR-GW-02 | yml 路由只读 | P0 | 路由唯一来源为 `echannel-agent-gateway/src/main/resources/application.yml`；无运行时增删改接口；改路由=改配置+重启 | 网关配置文件中仅见两条路由；前端无路由表、无路由增删改入口 |
| FR-GW-03 | 服务端探活与健康聚合（已下线） | P2 | 原 `HealthProbeService`（30s 轮询各目标 `/actuator/health`）与 `GET /api/v1/gateway/health` 聚合接口已随 `slim-code-30` 6.6 整段删除（该类与 `GatewayHealthController` 在当前代码中不存在） | `/api/v1/gateway/health` 返回 404；健康判断改看各服务 `/actuator/health` 与网关 `/actuator/health` 的 `status=UP` |
| FR-GW-04 | 网关只读路由/单目标健康接口（已下线） | P2 | 原 `GET /api/v1/gateway/routes`（`GatewayRoutesController`）与 `GET /api/v1/gateway/health/{id}` 已随 `remove-gateway-view-agent-rate-limit` 删除；前端网关只读视图已移除 | `/api/v1/gateway/routes` 与 `/health/{id}` 返回 404；前端无网关视图且不请求 `/routes`；`/api/v1/gateway/health` 正常返回 |
| FR-GW-05 | Trace/User 头透传 | P0 | `TraceHeaderFilter` 最高优先级：缺失则生成 `X-Trace-Id`，写 MDC 与响应头并注入下游；`X-User-Id` 原样透传；不鉴权 | 响应头含 `X-Trace-Id`；下游日志 traceId 与请求一致；`X-User-Id` 贯通到 rdmp 操作人字段 |
| FR-GW-06 | Agent 路由限流（已实现） | P1 | `RateLimitFilter` 仅拦 `/api/agent/**`（OPTIONS 放行），单机令牌桶（capacity 10、refill 5/s，`gateway.rate-limit.*` 可配），超限 HTTP 429 + `{code:4290,message:"请求过于频繁，请稍后再试",traceId}`；`/api/rdmp/**` 与网关自有接口不受影响 | 连续请求 `/api/agent/**` 超过容量后返回 429 且 `code=4290`、message 含「请求过于频繁」、traceId 一致；同时请求 `/api/rdmp/**` 与 `/api/v1/gateway/health` 不被 429；修改阈值重启后拒绝行为变化（已实现并有单测：`RateLimitFilterTest`、`TokenBucketTest`） |

### 6.4 前端控制台（FR-WEB）

| 编号 | 需求 | 优先级 | 简述 | 验收要点 |
|---|---|---|---|---|
| FR-WEB-01 | 统一 shell 与视图切换 | P0 | Vue 3 + Vite + TS + Element Plus；顶栏**四视图**（需求/字典/流程/运维台；网关只读视图已移除，对话改为右下浮动抽屉，`App.vue`）；无 vue-router、无 pinia；默认视图为需求管理；顶栏任一时刻只显示另外三个入口（品牌 + 至多三个文字按钮）；固定「所有回答仅供参考，不构成操作依据」提示 | 四个视图可切换且当前视图入口隐藏；`package.json` 无路由库/pinia 依赖；顶栏可见「仅供参考」 |
| FR-WEB-02 | 统一请求出口与错误处理 | P0 | 所有 `/api/**` 固定经网关（Vite proxy → 8080；`VITE_GATEWAY_URL` 默认空=同源）；自动注入 `X-Trace-Id` / `X-User-Id`（http 默认 `anonymous`；Agent 控制台固定 `web-console`）；解包 `{code,message,data,traceId}`；失败抛 `ApiError`；网关不可达统一提示「网关请求失败」，无直连兜底 | 浏览器网络面板请求均指向 `/api/...`；网关停掉时页面显示网关不可达/请求失败提示；非 JSON 或非 0 code 显示错误提示 |
| FR-WEB-03 | 对话（右下浮动抽屉） | P0 | `ChatPanel`：以右下浮动按钮唤起右侧抽屉；用户/助手气泡、发送中状态、Ctrl+Enter、新建会话；展示置信度、降级标识与原因、evidence（source/line/ts/snippet）、模型与 token；错误气泡；**V2.0 按 §7.5/§8.5 增加步骤展示、澄清交互与友好文案** | 对话可发送并渲染回复与元信息；L2 拦截显示降级与可读原因；`newland` 下显示真实模型输出；不出现内部术语（见 §8.6） |
| FR-WEB-04 | 运维台（运行摘要与工具清单） | P0 | `StatusView`：运行摘要（环境/模型通道/会话存储/工具数/默认分级）与工具清单及权限标签，数据来自 `GET /api/v1/admin/health/summary` 与 `GET /api/v1/admin/tools`；只读页面，含手动刷新与最近刷新时间，接口不可达时如实提示并清空数据（不展示占位值） | 运维台显示当前 profile/model/sessionStore；工具清单与注册工具一致（当前 6 项，只读 3 / 写操作 3）且标签正确；刷新后与后端一致；接口不可达时显示「不可达」提示且无编造数据 |
| FR-WEB-05 | 需求视图与详情抽屉 | P0 | `RequirementsView` + `RequirementDrawer`：8 状态统计卡、过滤与分页、新建需求弹层（校验/置灰防重）、详情抽屉（字段编辑带 version、1005 自动刷新、流转按钮按状态机与 reviewer 显隐、评论正序、历史倒序时间线、字典翻译）；当前用户切换写入 `localStorage['rdmp.userId']` | 新建需求后列表与统计更新；提交评审/审批/启动开发/验收/关闭全链 UI 可操作；非审批人不见通过/驳回按钮，切换 reviewer 后可见；1005 提示并刷新；评论/历史同步 |
| FR-WEB-07 | 字典视图 | P0 | `DictsView`：类型切换、项表格（code 只读）、新增/编辑弹层（label/sort/color/status/remark 带 version）、删除二次确认（1009 提示）、启停 | 字典类型可切换；改 label/color 后刷新列表；删除被引用项展示 1009 文案；code 编辑态只读 |
| FR-WEB-08 | 网关只读视图（已移除） | P2 | 原 `GatewayView` 与顶栏「网关」入口已随 `remove-gateway-view-agent-rate-limit` 删除；保留 `fetchGatewayHealth` 供需要时读取健康聚合 | 前端无网关视图与路由表请求；`npm run typecheck && npm run build` 通过 |
| FR-WEB-09 | 构建与类型检查 | P0 | `npm run typecheck`（`vue-tsc --noEmit`）与 `npm run build`（typecheck + vite build）通过；无 test/lint 脚本（已知缺口） | 两条命令退出码 0；产物可预览 |
| FR-WEB-10 | 请求超时与 429 提示（已实现） | P1 | `http.ts` 使用 AbortController 实现默认 60s 超时（`timeoutMs` 可覆盖，chat 180s：`client.ts:30-36`），超时抛 `ApiError` 可读提示；429 message 经同一错误气泡展示（`http.ts:34,68-98`） | 上游挂起时超时后出现「请求超时…请稍后重试」错误气泡；返回 429 时气泡显示「请求过于频繁，请稍后再试」 |

---

## 7. 多轮思考与问答需求（本期新增，V2.0）

本章是 V2.0 的核心增量，目标：**基于 AgentScope 实现面向用户问题的多轮思考与问答，优化当前用户问答方式，使其更友好**。实现时不得削弱既有守门、脱敏、审计、工具授权与会话边界。

### 7.1 现状问答链路与痛点分析

**当前对话链路（事实）**：

1. **HTTP 入口**：`POST /api/v1/chat`（经网关 `/api/agent/api/v1/chat`），`ChatController.chat()` 校验 `sessionId/input/allowedTools/maxRounds`（`ChatRequest.java:8-22`），从 `SessionStore` 加载会话、追加 user 消息、构造 `AgentRequest`（含 `DialogueExchange` 槽位通道），调用 `@Primary` 的 `AgentRuntime`，追加 assistant 消息并保存（`ChatController.java`，原 37-72 行已越界，该文件现 57 行）。
2. **主运行时**：`AgentScopeDialogueRuntime`（`@Component @Primary`，`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AgentScopeDialogueRuntime.java`）。它从 `SessionStore` 取最近 `historyRounds×2` 条消息折成 AgentScope 消息，构建一个 `ReActAgent`（`maxIters = min(maxRounds, 16)`）承载「理解 → 决策 → 执行 → 复核」循环；模型经 `AgentScopeModelAdapter` 回到 `GuardedModelGateway`（守门、脱敏、审计仍在网关），工具只注册 `rdmp_requirement_create/query/approve` 三件并统一套 `AuthorizingAgentTool`。
3. **工具调用**：模型输出单个 JSON（`{"tool","arguments"}` 或 `{"tool":null,"answer"}`）；`AgentScopeModelAdapter` 把前者解释成 `ToolUseBlock`、后者解释成文本块。`READ_ONLY` 默认放行，WRITE 必须在请求 `allowedTools` 显式列出；被拒与失败都不会落到用户面前，而是记进 `ToolRunRecorder` 后由运行时统一出文案；同一「工具+入参」在一次请求内只执行一次，防止 agent 循环重复写入。
4. **四条出口**：被拒 → 「需要先授权」；执行成功 → 结论/依据/下一步/已记下的信息 + evidence/actions；缺必填 → 结构化澄清（只列 `ToolFieldPolicy` 声明的必填项，字段名用中文）；无工具且有文本 → 自然回答；其余 → 降级（含追踪号）。非工具问题不再被工具协议劫持。
5. **流式/非流式**：当前为**非流式**，一次性返回 `ApiResponse<ChatResponse>`；前端发送期间只显示「推理中…」（`ChatPanel.vue:136`），无阶段进度。
6. **会话存储**：`SessionData` 只含 `messages`（角色/内容/时间）与 `attributes`（`SessionData.java:9-18`）；`memory` 保留最近 20 条、TTL 120 分钟（`InMemorySessionStore.java:40-43`），Redis 为 v2 行格式、兼容 v1（`RedisSessionStore.java:54-127`）；槽位快照存 `attributes.dialogueSlots`（`DialogueSlots.java:25-27`）。
7. **脱敏/守门/降级**：所有模型调用经 `GuardedModelGateway`，逐条 inspect、L2 拒绝、L1 脱敏、超 32768 字节拒绝、审计只记哈希与元数据（`GuardedModelGateway.java:29-54`）；`DefaultAgentRuntime` 捕获 `ModelAccessDeniedException` 与运行时异常后返回 `AgentReply.degraded(...)`（`DefaultAgentRuntime.java:61-69`）。
8. **前端展示**：`ChatPanel` 渲染 `data.text` 原样文本、置信度、降级标签、`degradeReason`、evidence、模型/token；发送期间仅显示「推理中…」；空状态提示为排障示例；工具授权说明为内部开发口吻（`ChatPanel.vue`）。静态页 `echannel-agent-app/src/main/resources/static/index.html` 同构（原 `:292-303,405` 行号已失准）。

**痛点清单（P-01 ~ P-12）**：

> 引用说明（2026-12-29 普查）：下表中的 `RequirementDialogueRuntime`、`LlmToolCallPlanner`、`FieldDerivation` 等类已随 `agentscope-qa-runtime` / `consolidate-modules-and-unify-dto` 从代码中移除，其行号引用不再可点开；涉及「旧运行时」的结论保留为当时记录，当前主运行时为 `AgentScopeDialogueRuntime`（见 7.1 第 2 条）。

| 编号 | 痛点 | 现状与证据 | 影响 |
|---|---|---|---|
| P-01 | 缺少真正的多轮思考 | `DefaultAgentRuntime` 单轮占位；旧 `RequirementDialogueRuntime` 只是 JSON 规划循环，无「思考-行动-观察」阶段模型 | 复杂问题无法分步推理、工具结果无法回灌继续思考。**处理状态**：已由 `openspec/changes/agentscope-qa-runtime` 处理（`ReActAgent` 承载循环，工具结果回灌模型） |
| P-02 | 普通问答被工具规划器劫持 | 旧 `@Primary` 运行时对所有 `/chat` 请求先要求模型输出工具 JSON，`tool=null` 时落到模板澄清 | 自然问题得到生硬模板。**处理状态**：已由 `qa-positioning-copy` + `agentscope-qa-runtime` 处理（无工具意图时走自然回答） |
| P-03 | 提示词定位与平台不符 | `DefaultAgentRuntime` 固定 SYSTEM_PROMPT「你是宁夏移动电渠的排障助手」（`DefaultAgentRuntime.java:26`） | 把「电子渠道 Agent 能力底座」窄化为排障助手，能力与身份表达错误。**处理状态**：已由 `openspec/changes/qa-positioning-copy` 处理（提示词改由 `DialoguePersona` 统一提供） |
| P-04 | 回复模板机械、暴露内部术语 | `executed()` 文本含「操作人 %s（X-User-Id）」「结论/证据/建议/置信度」硬模板（`RequirementDialogueRuntime.java:247-249`）；`clarified()` 含「已用上下文/推导字段/待确认字段/思考轮次」（`:270-274`）；`describe()` 输出 `system-generated`（`:290`）；降级原因含 `ToolNotAllowed / 授权`、`ToolCallInvalid / 参数`（`:103,105,155,157,165`）；evidence source 为 `rdmp_dialogue`（`:280`） | 用户看不懂；与「友好问答」目标冲突；可能泄露内部实现细节 |
| P-05 | 无结构化澄清协议 | 旧 `ChatResponse` 只有 9 个字段，无澄清字段列表 | 前端只能展示纯文本。**处理状态**：已由 `agentscope-qa-runtime` 处理（新增 `status`/`steps`/`clarification`，旧字段不变） |
| P-06 | 无思考步骤与进度展示 | 响应无 `steps`/阶段字段；前端加载态仅「推理中…」（`ChatPanel.vue:136`） | 用户等待无反馈，无法理解助手正在思考/调用工具/观察结果 |
| P-07 | 会话状态与页面续接弱 | `ChatPanel` 的 `sessionId` 与消息存在组件内存（`ChatPanel.vue:15-17,72-75`）；`App.vue` 用 `v-if` 切换视图会销毁重建组件（`App.vue:49-62`） | 切换视图或刷新即丢失对话上下文；无法演示「多轮续接」 |
| P-08 | 错误/降级提示不友好 | `DefaultAgentRuntime` 降级文案「守门层」「本地模型通道」偏技术（`DefaultAgentRuntime.java:62-68`）；未预期异常直接拼类名（`GlobalExceptionHandler.java:34-38`）；`ChatPanel` 原样展示 `degradeReason`（`ChatPanel.vue:123-125`） | 用户不知道该怎么处理；技术细节外泄 |
| P-09 | 引导文案偏离平台定位 | 空状态示例「分析最近 10 分钟认证失败的原因」、输入提示「描述现象、实例与时间窗」、工具授权说明「默认拒绝；需配置真实模型通道」（`ChatPanel.vue:101-103,143,147`；静态页 `index.html:292-298`） | 把底座演示引导成排障工具；内部开发提示暴露给产品用户。**处理状态**：已由 `openspec/changes/qa-positioning-copy` 处理（Vue 对话面板与静态演示页文案已同步替换） |
| P-10 | 会话写入时序与注释不一致 | `ChatController` 调用运行时前只把 user 消息 append 到内存对象、未 `save`（`ChatController.java:47-49,60-64`）；运行时再次 `sessionStore.load`（`RequirementDialogueRuntime.java:71`），读到的是上一轮历史；规划器通过内容比对去掉重复的当前输入（`LlmToolCallPlanner.java:127-140`） | 当前功能可用但实现脆弱；多写路径（控制器 + 运行时）易导致槽位/历史覆盖 |
| P-11 | 无统一运行时切换与 AgentScope 适配 | 旧实现未引入 AgentScope，循环与工具编排手工拼接 | 无法基于框架做 ReAct 多轮。**处理状态**：已由 `agentscope-qa-runtime` 处理（`agentscope-core:2.0.5` + `ReActAgent`，模型仍走 `GuardedModelGateway`） |
| P-12 | 降级/超时路径不完整 | DashScope/Ollama/Agnes 裸 `RestClient.builder().build()` 无显式超时；newland 读超时默认 3000000ms（`AgentProperties.java`，原标注 208-209 行已越界）；前端 chat 超时 180s（`client.ts:34`） | 上游挂起时用户长时间等待或线程耗尽；与实际对话体验不匹配 |

### 7.2 目标与设计原则

- **目标**：用户提问后，助手基于 AgentScope 完成多轮「理解 → 思考/计划 → 行动（工具调用）→ 观察 → 再思考 → 收口/澄清」；会话内保持上下文与已收集信息；回复友好、结构化、可解释；全过程受既有守门与授权约束；异常时诚实降级。
- **原则**：
  1. **用户问题为中心**：普通问答与任务型问答统一入口；不需要工具的问题自然回答，不强行进入工具 JSON 协议。
  2. **有界思考**：轮次受 `maxRounds` 约束并早停；不展示模型私有思维链，只展示面向用户可读的步骤摘要（理解/计划/行动/观察/答复）。
  3. **澄清优先于猜测**：关键字段缺失时结构化追问，保留已收集信息；不编造业务值。
  4. **安全不降级**：出网守门、脱敏、L2 拦截、审计、工具目录白名单、WRITE 显式授权（默认拒绝）必须保留，不因多轮或框架接入出现旁路。
  5. **友好透明**：用户可见文本禁用内部术语（§8.1）；错误/降级给出原因、下一步动作与 `traceId`；写操作明确「已执行/未执行」。
  6. **向后兼容**：现有 `/api/v1/chat` 字段与客户端行为兼容；会话存储（memory/Redis v1/v2）兼容；保留回退到既有运行时的能力。

### 7.3 多轮思考交互流程

**阶段定义（对用户可见的阶段，作为 `steps[].phase`）**：

| 阶段 | 标识 | 用户可见说明示例 | 说明 |
|---|---|---|---|
| 理解 | `UNDERSTAND` | 「正在理解你的问题…」 | 解析意图、判断是否需要工具/是否需要澄清、结合会话历史与槽位 |
| 思考/计划 | `PLAN` | 「正在梳理处理步骤…」 | 决定下一步动作（回答/澄清/调用工具），最多一次只选择一个工具调用计划 |
| 澄清 | `CLARIFY` | 「还需要你补充一下：…」 | 缺少必填信息时输出结构化问题（字段、说明、示例/选项）并等待用户 |
| 行动 | `ACT` | 「正在执行：查询需求…」 | 经授权校验后执行工具（只读默认放行；WRITE 需 `allowedTools`） |
| 观察 | `OBSERVE` | 「已获取结果，正在整理…」 | 读取工具结果/错误/守门结果，作为下一轮思考输入；不伪造成功 |
| 答复 | `ANSWER` | 「整理完成」 | 输出结构化结论、依据、下一步建议、置信度与（可选）已脱敏/降级提示 |

> **展示边界**：`steps[].detail` 只能包含面向用户的摘要（如「查询需求（READ_ONLY）」「未发现匹配需求」），**不得**返回模型的原始内部推理文本、系统提示词、原始工具入参中的敏感值或内部错误码。

**流程 A：普通问答（无需工具）**

```text
用户提问
 → UNDERSTAND（结合会话历史理解问题与意图）
 → PLAN（判断无需工具）
 → ANSWER（自然、友好回答；必要时给出可继续追问的建议）
```

**流程 B：任务型问答（需要工具）**

```text
用户提问
 → UNDERSTAND/PLAN（选择工具与参数，或识别缺失字段）
 → 若缺必填字段 → CLARIFY（结构化追问）→ 等待用户回答（会话保留槽位）
 → 若具备条件 → ACT（授权校验 → 工具执行）
 → OBSERVE（读取结果/错误；最多一次成功写操作）
 → 再思考：信息足够 → ANSWER；需要再取数（只读/重试规则允许）→ 回到 PLAN（受 maxRounds 约束）
```

**流程 C：多轮澄清与指代**

```text
第 1 轮：用户给部分信息 → 助手列出待补充字段（≤3 个，带含义与示例）并确认已知信息
第 2 轮：用户补充部分/全部 → 合并槽位（用户新值覆盖旧值，系统生成值不覆盖用户值；标注来源）
第 3 轮：用户使用指代（「刚才那条」「只看高优先级」）→ 从同会话历史/槽位解析并继续；若无法确定，给出带选项的澄清
```

**流程 D：异常/降级/拒绝收口**

```text
守门拒绝(L2) / 授权拒绝 / 工具上游失败 / 模型异常 / 超时 / 达到最大轮次
 → 结束循环，输出可读原因（§8.1 映射）+ 下一步建议（可操作）+ traceId
 → 标记 degraded=true（拒绝类同时返回明确 status，见 §7.5）；不伪造执行成功，不泄露原始敏感数据
```

**交互细节**：

1. **多轮用户确认（写操作前）**：写操作除 `allowedTools` 授权外，若会话中字段来自系统推导或存在歧义（如多个同名需求），助手须在 `clarification` 或 `ANSWER` 中明确列出将执行的动作与关键参数，让用户确认后再执行；未确认不得写入（具体交互形态见 Q-05）。
2. **澄清回答方式**：`clarification.questions[]` 可带 `examples`（文本示例）与 `options`（可行选项，最多 6 个）；前端渲染为可点击选项或输入框。用户回答仍以普通 `input` 提交（同一 `sessionId`），服务端基于槽位合并。
3. **会话内重试**：写操作成功后不得重复执行；上游失败只反馈可读原因，不自动重放写操作（项目编码生成的自动重试已随项目能力下线移除）。
4. **早停与上限**：达到最终答复、需要用户澄清、状态无变化、被拒绝/降级、达到 `maxRounds` 时立即结束；达到上限时返回已收集信息、未完成事项与可继续的提示，不空转。

### 7.4 会话状态与状态流转

**请求内状态机（服务端处理阶段）**：

```text
RECEIVED
  -> UNDERSTANDING
  -> PLANNING
     |-- 需要澄清 --> CLARIFYING --> ANSWERED(等待用户；本次响应 status=CLARIFYING)
     |-- 需要工具 --> ACTING --> OBSERVING --> PLANNING（受 maxRounds 约束）
     `-- 直接回答 --> ANSWERING --> COMPLETED
  -> 任一阶段失败/拒绝/超时/达到上限 --> DEGRADED（status=DEGRADED，degraded=true）
```

**响应状态枚举（`ChatResponse.status`）**：

| 状态 | 含义 | 典型 `degraded` |
|---|---|---|
| `COMPLETED` | 已给出最终答复（含工具执行成功后的结论） | 通常 false；若历史降级路径仍可使用 |
| `CLARIFYING` | 需要用户补充/确认信息；`clarification` 非空 | false |
| `DEGRADED` | 守门拒绝、授权拒绝、模型/工具异常、超时或达到上限仍无法收口 | true |

**会话持久化状态（`SessionData.attributes`，规划）**：

| 键 | 内容 | 兼容要求 |
|---|---|---|
| `dialogueSlots`（已有） | 当前工具意图、已收集字段、来源（user/system）、待确认字段（`DialogueSlots.java:25-27`） | 保留现有 JSON 结构；新增字段只能可选项，旧数据缺省可读 |
| `qaState`（待实施，建议） | `{stage, status, pendingQuestions:[{field,label,question,examples,options}], collected:{}, lastTool, turnCount, updatedAt}` | 缺失时按初始状态处理；Redis v1/v2 兼容；只存面向用户的摘要 |

**会话与记忆规则**：

- **会话键**：仍为 `sessionId`（前端生成/用户传入）；同一 `sessionId` 跨请求恢复历史消息、槽位和 `qaState`；不同 `sessionId` 严格隔离（不跨会话共享记忆）。
- **历史注入**：沿用 `agent.dialogue.history-rounds`（默认 10，`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/config/AgentProperties.java`），取最近 N 条消息作为模型上下文；当前输入不得重复注入（规划去重现由 `AgentScopeDialogueRuntime` 承载；原 `LlmToolCallPlanner.trimHistory` 已随该类移除）。
- **写入时序修正（待实施）**：建议由控制器在调用运行时前不持久化中间态，运行时只返回更新后的 `SessionData` 增量（或统一由控制器在 `invoke` 返回后一次写回消息 + 槽位 + `qaState`），消除 P-10 的双写/时序歧义。
- **条数与 TTL**：沿用保留最近 20 条、TTL 120 分钟（`InMemorySessionStore.java:40-43`、`RedisSessionStore.java:54-62`）；超 64KB 裁剪到 10 条（调整后须保证澄清状态不因裁剪丢失关键字段，必要时将 `qaState` 单独保留）。
- **敏感数据**：会话只存对话摘要、结构化槽位与步骤摘要，不存模型私有思维链原文；出网前仍经守门脱敏（§7.6）。

### 7.5 接口与数据契约

#### 7.5.1 `POST /api/v1/chat`（保留路径，向后兼容扩展）

**请求体**（扩展自 `ChatRequest.java:8-22`）：

| 字段 | 类型 | 必填 | 默认 | 说明 |
|---|---|---|---|---|
| `sessionId` | string | 是 | — | 会话标识；同会话多轮共享历史与槽位 |
| `input` | string | 是 | — | 用户输入，≤20000 字符 |
| `allowedTools` | string[] | 否 | `[]` | WRITE 工具显式授权列表（只读工具默认放行）；默认全不勾选 |
| `maxRounds` | int | 否 | `8` | 单次请求最大推理轮次；上限 16（`AgentRequest.java:20-34`） |
| `mode` | string | 否 | `"auto"` | 预留：`auto`（默认，自动判断问答/工具）；其他值暂不承诺，待评估（见 §13） |

**响应体**（`ApiResponse<ChatResponse>`；新增字段在旧客户端中被忽略，向后兼容）：

| 字段 | 类型 | 变化 | 说明 |
|---|---|---|---|
| `sessionId` | string | 保留 | 会话标识 |
| `taskId` | string | 保留 | 任务/链路标识 |
| `status` | string | **新增** | `COMPLETED` / `CLARIFYING` / `DEGRADED` |
| `text` | string | 保留（样式升级） | 面向用户的友好回复；按 §8.3 结构组织；保留「结论/依据/下一步/置信度」可读信息；不得含内部术语 |
| `steps` | array | **新增** | 思考/执行步骤列表：`[{index:int, phase:"UNDERSTAND"/"PLAN"/"CLARIFY"/"ACT"/"OBSERVE"/"ANSWER", title:string, detail:string, status:"RUNNING"/"DONE"/"SKIPPED"/"FAILED", toolName?:string, elapsedMs?:int}]`；无步骤时可为空数组 |
| `clarification` | object\|null | **新增** | 澄清信息：`{reason:string, collected:{field:value}, questions:[{field:string, label:string, question:string, examples?:string[], options?:string[]}]}`；`status=CLARIFYING` 时非空 |
| `evidence` | array | 保留 | `Evidence[]`；工具调用时 source 使用面向用户的工具名或可读来源（内部实现名可保留在 `toolName`，不得作为唯一信息） |
| `confidence` | string | 保留 | `HIGH` / `MEDIUM` / `LOW`；按实际判断（不再固定为单一值） |
| `actions` | array | 保留 | `Action[]`；写操作动作标注风险与是否需要确认 |
| `usage` | object | 保留 | 累计真实用量：`promptTokens/completionTokens/latencyMs/model`（多轮累计，不得固定为不可用） |
| `degraded` | boolean | 保留 | 是否降级/被拦截/未完成 |
| `degradeReason` | string\|null | 保留（口径升级） | **面向用户可读中文原因**（如「内容包含疑似密钥，已在出网前拦截」）；内部技术原因写日志与 `traceId`，不直接作为用户文案 |
| `maskedFields` | string[] | **新增（可选）** | 本次输入被脱敏的字段类别（如 `mobile`、`email`、`privateIp`），用于展示「已脱敏」提示；不返还原值 |
| `traceId` | string | 保留于 `ApiResponse` | 排障用；错误提示中可展示（`ApiResponse.java:5-13`） |

**错误/状态码约定**：

| 场景 | HTTP | 响应 | 用户提示（示例） |
|---|---|---|---|
| 参数校验失败（sessionId/input 为空或超长、maxRounds>16） | 400 | `code=400` | 「问题内容不能为空，最多 20000 字」等 |
| 请求过于频繁（网关限流） | 429 | `code=4290` | 「请求过于频繁，请稍后再试」 |
| L2 守门拒绝 | 200 | `code=0`，`status=DEGRADED`，`degraded=true`，`degradeReason` 可读 | 「内容包含疑似密钥的内部信息，为保护数据安全已拦截；请删除后重试」 |
| 工具未授权（WRITE 未在 `allowedTools`） | 200 | `code=0`，`status=DEGRADED`，`degraded=true` | 「这是写操作，需要先授权；请在输入框下方勾选对应操作后再试」 |
| 模型通道不可用/超时 | 200 | `code=0`，`status=DEGRADED`，`degraded=true` | 「助手暂时无法连接模型服务，请稍后重试（追踪号：traceId）」 |
| 工具/上游 RDMP 失败 | 200 | `code=0`，`status=DEGRADED`，`degraded=true` | 「需求平台暂时不可用，本次未执行任何写入，请稍后重试」 |
| 达到最大轮次未收敛 | 200 | `code=0`，`status=CLARIFYING` 或 `DEGRADED`（待确认，建议 CLARIFYING + 剩余清单） | 「我还需要你确认以下信息才能继续：…」 |

**流式接口（P1 可选，本期待确认 Q-02）**：如确认需要，新增 `POST /api/v1/chat/stream`（SSE），事件类型建议 `step`（阶段更新）、`delta`（文本增量）、`clarification`、`done`（最终摘要）、`error`；本期若不做流式，前端以 `steps` 一次性返回后按阶段回放展示。**不得**在未确认前改变既有 `/chat` 契约。

#### 7.5.2 数据与兼容

- `SessionData` 消息、`attributes.dialogueSlots`、Redis v1/v2 编码对外保持可读；新增 `qaState` 为可选属性，缺失按初始状态处理。
- 旧客户端仅读 `text/evidence/confidence/usage/degraded` 时行为不受影响；新字段未产生时返回 `status=COMPLETED`（或 `DEGRADED`）与空数组/null。
- 所有时间以 `Instant` ISO-8601 字符串返回（前端类型定义在 `echannel-agent-web/src/types.ts`，原 `Evidence.ts` 已并入该文件；后端序列化由 `ChatResponse` 的即时类型保证）。

### 7.6 AgentScope 实现约束

> **依赖现状（2026-12-23 规划时事实，现状已变化）**：当时根 pom 与 `echannel-agent-model`、`echannel-agent-app` 两模块的 pom 均未引入 AgentScope 依赖。**截至 2026-12-29 已落地**：根 `pom.xml` 置 `agentscope.version=2.0.5`，`echannel-agent-app/pom.xml` 与 `echannel-agent-runtime/pom.xml` 各引 `agentscope-core`，runtime 另引 `agentscope-a2a-spring-boot-starter`、`agentscope-agui-spring-boot-starter`（`echannel-agent-model` 模块已并入 `echannel-agent-core`）。下述条目为当时的实施约束记录，Q-01 的版本与私服可得性问题已由实际落地结案。

1. **适配落点与分层**：
   - 新增 AgentScope 适配器实现 `AgentRuntime` 端口（`echannel-agent-core/src/main/java/com/nxch/agent/core/runtime/AgentRuntime.java`），业务与控制器只依赖端口，不直接依赖 AgentScope API（实际落点：`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AgentScopeDialogueRuntime.java`）。
   - 适配器替换当前 `@Primary` 的通用对话主路径（`DefaultAgentRuntime` 保留作为降级实现；`RequirementDialogueRuntime` 的 RDMP 槽位/字段策略/授权逻辑通过工具适配与字段策略复用，或迁移为适配器的工具目录与策略插件）。
   - 配置开关（建议 `agent.runtime.type=agentscope|legacy`，默认值待确认 Q-06）用于灰度与回退；开关关闭时行为保持 V1.x 兼容。
2. **模型调用约束**：
   - AgentScope 的模型调用必须经现有 `ModelGateway`（`@Primary` 为 `GuardedModelGateway`，`ModelGatewayConfig.java:15-21`）适配其模型接口；**禁止**新增直连 `RawModelGateway`、`RestClient` 或绕过守门的调用路径。
   - 每条消息仍经 `Gatekeeper.inspect`（L2 拒绝、L1 脱敏、体积上限 32768 字节）与 `AuditLogger`（只记哈希与元数据，`GuardedModelGateway.java:29-54`）；多轮历史注入同样受守门约束；历史体积超限时先裁剪历史而不是绕过守门。
   - 保留模型通道 profile（`mock/dashscope/ollama/agnes/newland`）与超时配置；`mock` 通道不支持工具 JSON 时须友好提示，不得伪造工具调用成功。
3. **工具接入约束**：
   - 将现有 `AgentTool`（`ToolRegistry` 注册；`name()` snake_case；`inputType()` 强类型 record；`Permission` 枚举）适配为 AgentScope 工具；不改变既有工具契约与 `ToolRegistry.require` 默认拒绝。
   - 对话工具目录继续受白名单约束（当前 4 个需求工具；2 个只读演示工具是否对对话可选按 Q-03 结论默认不加入对话目录）。模型输出不在目录/未注册的工具名一律拒绝。
   - 执行前继续走 `authorize()`（READ_ONLY 默认放行；WRITE 必须在 `allowedTools` 显式列出）与强类型参数绑定/未知参数拒绝（由 `AgentScopeDialogueRuntime` 承担，原 `RequirementDialogueRuntime` / `LlmToolCallPlanner` 的分工已合并）；字段缺失按 `ToolFieldPolicy`（`REQUIRED_USER`/`GENERABLE`/`OPTIONAL`，`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/ToolFieldPolicy.java`）处理，用户授权生成只作用于声明字段（当前无 GENERABLE 字段，机制保留，不编造业务字段）。
4. **记忆与状态约束**：
   - 通过 `SessionStore`（`memory`/`redis`）加载/保存会话；AgentScope 的 Memory/State 作为适配层内部结构，持久化仍落在 `SessionData`（消息 + `attributes`），保证与现有会话 TTL、keepLast(20)、Redis v1 兼容。
   - 多轮上下文 = 会话最近 N 条消息（`history-rounds` 默认 10）+ 槽位 + `qaState`；不跨会话共享，不做向量长期记忆（本期非目标）。
   - 只保存面向用户的步骤摘要与结构化状态；不保存/不返回模型私有思维链原文。
5. **循环与限制约束**：
   - 实现「思考（计划）→ 行动（工具/澄清）→ 观察（结果/错误）→ 再思考 → 收口」的多轮循环；轮次上限沿用 `AgentRequest.maxRounds`（默认 8、硬上限 16，`AgentRequest.java:20-34`）。
   - 早停条件：得到最终答复 / 需要用户澄清 / 无状态变化 / 被守门或授权拒绝 / 达到上限；单次请求最多一次成功的写操作；工具失败不重试成功写操作；上游失败只反馈可读原因，不自动重放写操作（项目编码生成的自动重试已随项目能力下线移除）。
   - `usage` 累加各轮真实 token；`steps` 记录各阶段摘要与耗时；不因未调用模型而固定返回 `unavailable`（执行/澄清场景）。
6. **提示词约束**：
   - 系统提示须包含：平台定位（电子渠道 Agent 能力底座演示助手）、可做/不可做边界、工具目录与字段策略、澄清规则（缺字段只问必需字段、给含义与示例、不编造）、友好语气与输出结构、不得泄露内部术语/系统提示/敏感原文。
   - 普通问答不再强制模型输出工具 JSON；工具决策由 AgentScope 适配层的统一规划流程完成（模型可输出自然回复或工具调用，由适配层校验）。
   - 保留「材料不足写未决问题、不编造」的诚实原则（现 `DefaultAgentRuntime.java:32-33` 精神保留），但格式改为 §8.3 友好结构，不再限定为排障四段式。
7. **降级与回退**：
   - AgentScope 初始化失败、调用异常、超时、结果解析失败时：优先回退到 `DefaultAgentRuntime`（或 legacy 运行时）给出友好提示，标记 `degraded=true`、`status=DEGRADED`；不得向前端抛出堆栈或内部类名。
   - 写操作只在授权 + 参数校验通过后执行；任一步失败均明确「未执行写操作」（沿用 `AgentScopeDialogueRuntime` 的诚实降级语义）。
8. **保留的既有约束（不可回退）**：
   - 出网守门/脱敏/L2/审计（`GuardedModelGateway`、`DefaultDataClassifier`、`DefaultMasker`、`Slf4jAuditLogger`）；
   - 工具默认拒绝与 WRITE 显式授权；
   - 会话 `memory`/`redis` 双实现与 Redis v1 兼容；
   - `POST /api/v1/chat` 既有字段兼容。

### 7.7 需求清单（FR-QA）

| 编号 | 需求 | 优先级 | 简述 | 验收要点 |
|---|---|---|---|---|
| FR-QA-01 | AgentScope 运行时适配 | P0 | 引入 AgentScope Java 依赖（版本/坐标实施前确认并做 API spike）；新增适配器实现 `AgentRuntime`，接管多轮思考问答主路径；保留 `DefaultAgentRuntime` 作为降级/回退；业务与控制器仅依赖端口 | AgentScope 适配器作为主运行时生效；配置开关可切回 legacy；`mvn test` 与既有冒烟不回归；适配层不直连 Raw 模型（审计有记录） |
| FR-QA-02 | 多轮思考循环 | P0 | 实现「理解 → 计划 → 行动 → 观察 → 再思考 → 答复/澄清」循环，受 `maxRounds`（默认 8，硬上限 16）约束；早停；单次请求最多一次成功写操作；达到上限输出可读收口 | 单次请求可产生多阶段 `steps`；`maxRounds=2` 时不超过 2 轮；超限不空转、不编造、不超时；`usage` 累计真实值 |
| FR-QA-03 | 会话记忆与上下文注入 | P0 | 同一 `sessionId` 恢复历史消息（最近 `history-rounds` 条）、槽位与 `qaState`；不同 `sessionId` 隔离；当前输入不重复注入；历史受守门与条数限制 | 同一会话两轮可继承上文；新 `sessionId` 不继承；Redis v1 旧数据可读、v2 往返一致；历史不超配置条数 |
| FR-QA-04 | 澄清追问与槽位继承 | P0 | 缺必填字段/需确认时返回结构化 `clarification`（≤3 个问题，含字段、标签、问题、示例/选项、已收集信息）；用户补充后槽位合并（用户值优先）；不清空已收集信息 | 输入「帮我建一条需求」返回 `status=CLARIFYING` 且 `clarification.questions` 含 `title`；第二轮补充后保留已收集字段；澄清文案不含「模型未选择工具」等内部措辞 |
| FR-QA-05 | 工具调用与授权 | P0 | 工具经 AgentScope 适配并受目录白名单约束；READ_ONLY 默认放行；WRITE 必须 `allowedTools` 显式授权（默认拒绝）；参数强类型校验；拒绝与失败可读提示且不伪造成功 | 未授权 WRITE 返回 `status=DEGRADED`、可读中文提示、不写入；授权后执行成功；幻觉工具名/非法参数被拒且无可写副作用 |
| FR-QA-06 | 普通问答与任务问答统一入口 | P0 | 同一 `/api/v1/chat` 同时支持普通问答（无需工具时自然回答）与任务型问答（需要工具时多轮思考与调用）；普通问答不再返回 JSON 规划模板 | 输入「你能做什么？」返回 `status=COMPLETED`、能力范围说明、无工具调用；输入「查询需求」走工具流程 |
| FR-QA-07 | 步骤与状态输出 | P0 | 响应新增 `status`、`steps`（阶段枚举、摘要、状态、工具名、耗时）；前端可展示阶段进度；不暴露私有思维链与内部错误码 | `steps[].phase` 仅限枚举；`status` 与 `clarification`/`degraded` 一致；前端可见阶段展示；`steps.detail` 无内部术语 |
| FR-QA-08 | 友好回复与结论结构化 | P0 | `text` 按 §8.3 组织（我理解的问题/结论/依据/下一步建议/待确认/置信度说明），语气友好；写操作明确「已执行/未执行」及结果摘要 | 回复包含结构化要点与用户下一步；不含 P-04 列出的内部术语；置信度与 `usage` 与响应一致 |
| FR-QA-09 | 异常/降级/超时友好提示 | P0 | L2 拦截、模型不可用/超时、工具/上游失败、未授权、429、网关不可达、达到上限均有可读中文提示 + 下一步动作 + traceId；不显示堆栈/内部类名 | 各异常场景响应 `degraded=true`/对应状态且文案符合 §8.1 映射；无 `Exception` 类名或堆栈；429/超时前端气泡显示可读文案 |
| FR-QA-10 | 脱敏与守门提示 | P0 | 出网前守门规则不变；L1 脱敏后在响应中提示已脱敏（如 `maskedFields` 或可读提示），不返还原值；L2 拦截给出清晰可读提示，不泄露原文 | 含手机号输入 -> 出网内容为 `138****5678`（审计只记哈希）；含 `secret_key=...` -> 拦截、`degraded=true`、原文不出网；用户可见提示友好 |
| FR-QA-11 | 会话续接与前端状态保持 | P1 | 前端切换视图/刷新后保留当前 `sessionId` 与对话记录（`localStorage`/`sessionStorage` 或状态提升）；支持新建会话与恢复；不改变服务端会话语义 | 切到状态/需求视图再切回对话，历史消息与 sessionId 仍在；刷新后可继续上一会话（P1，按确认结果验收） |
| FR-QA-12 | 兼容与回归保障 | P0 | 会话存储、响应字段、模型通道、守门与工具授权兼容既有行为；旧客户端可用；`mvn test`、`scripts/e2e-smoke.ps1`、`scripts/smoke-rdmp.sh`、`npm run typecheck && npm run build` 回归通过 | 旧字段断言通过；新字段可缺省；测试与冒烟无回归；`AUDIT` 日志有 `model.chat` 记录 |

---

## 8. 友好度优化要求

### 8.1 文案与术语规范

**面向用户可见文本（`ChatResponse.text`、`degradeReason`、`clarification`、`steps[].title/detail`、前端对话气泡/提示/占位符/按钮）禁止出现内部术语**：

`ToolNotAllowed`、`ToolCallInvalid`、`system-generated`、`rdmp_dialogue`、`allowedTools`、`X-User-Id`、`X-Trace-Id`、`rdmp_*` 工具内部命名（可转成中文动作名）、`agent.*` 配置键、Java 异常类名/堆栈、`JSON` 协议提示（如「模型未选择工具」）。  
例外：运维台/运行摘要与开发者调试面板可展示诊断信息，但须与用户对话区分并以「开发者信息」标注。

**内部原因 → 用户文案映射（示例，验收按语义核对）**：

| 内部情形 / 原值 | 用户可见文案（建议） |
|---|---|
| `ToolNotAllowed / 授权`（WRITE 未授权） | 「这项操作会修改数据，需要先授权。请在输入框下方勾选对应操作后再试；本次未执行任何写入。」 |
| `ToolCallInvalid / 参数`（模型输出无法解析/参数非法） | 「我没能完全理解这项操作需要的信息。请补充或确认一下：{缺失/错误说明}。」 |
| 幻觉工具/非目录工具被拒 | 「当前对话不支持这项操作。我可以帮你查询需求，或在授权后创建/审批需求。」 |
| 上游 `RDMP code=1005`（乐观锁冲突） | 「这条数据刚刚被别人更新过，请刷新后再试。」 |
| 上游 `RDMP code=1008`（非审批人） | 「当前操作人不是这条需求的审批人，无法执行审批。」 |
| 上游不可用/超时 | 「需求平台暂时不可用，本次未执行任何写入，请稍后重试。（追踪号：{traceId}）」 |
| 模型通道不可用 | 「助手暂时无法连接模型服务，请稍后重试。（追踪号：{traceId}）」 |
| 模型输出被截断（`输出截断 / ModelOutputIncomplete`，含 `空回答`） | 「这次的回答因长度限制没能完整生成。可以把要求拆小一些（例如一次只让我办一件事），或先告诉我要看哪一部分；本次没有改动任何数据。（追踪号：{traceId}）」——分类标签「回答被截断」 |
| 降级原因未归类（兜底） | 「本次没能完成，原因暂未归类。可以把请求拆小一些或换成更具体的说法重试，并把追踪号发给我们排查。（追踪号：{traceId}）」——**已废弃**旧兜底句「本次操作未能完成，请稍后重试或换个说法。」 |
| L2 拦截 | 「输入中包含疑似密钥或敏感凭据，为保护数据安全已在出网前拦截。请删除后重试。」 |
| L1 脱敏触发 | 「已对输入中的手机号/证件号等敏感信息做脱敏处理，原始内容不会发送给外部模型。」 |
| 网关 429 | 「请求过于频繁，请稍后再试。」 |
| 请求超时 | 「请求超时（已等待 {n} 秒无响应），请稍后重试或简化问题。」 |
| 达到最大思考轮次 | 「我已经处理了 {n} 轮，还需要你确认以下信息才能继续：{待确认清单}。」 |
| 系统生成字段（如有，`GENERABLE` 机制保留） | 「已帮你生成 {字段中文名}：{值}（如不合适可以修改）。」 |

### 8.2 引导与澄清

- **空状态与引导**：对话空状态显示平台能力定位说明（如「我是电子渠道 Agent 能力底座演示助手，可以帮你了解平台能力、查询需求，或在授权后创建/审批需求」）与 3 个左右可点击示例（如「你能做什么？」「查询需求列表」「帮我建一条需求」）；不得使用排障场景示例作为唯一引导。
- **输入提示**：placeholder 改为面向任务的自然语言（如「描述你的问题或需求，Ctrl + Enter 发送」），不要求「现象、实例与时间窗」。
- **澄清质量**：一次最多追问 3 个字段；每个问题包含「字段名（中文标签）+ 为什么要问 + 示例」；有确定候选时提供选项（≤6 项）；同时展示已收集信息（「已记下：标题=登录失败重试」）。
- **不打断**：用户答非所问或暂不回答时保留已有槽位，告知仍缺什么，不清空、不责备；支持用户随时「新建会话」重来。
- **确认与可撤销**：写操作执行前对推导值/歧义值高亮说明；执行后给出结果编号/摘要，并提示下一步可做什么（如「新建后需提交评审才能审批」）。

### 8.3 步骤展示与结果结构化

- **步骤展示**：前端将 `steps` 渲染为可折叠时间线（图标 + 标题 + 摘要 + 耗时）；加载中显示当前阶段（如「正在理解问题…」「正在查询需求…」），替换单一的「推理中…」。仅展示面向用户摘要，不展示原始思维链、系统提示词或敏感入参原文。
- **结论结构**（`text` 或配合结构化块展示）：建议包含以下可读小节，允许按问题类型裁剪，但友好性要求一致：
  1. **我理解的问题**（可选，一句话复述）
  2. **结论**（先给直接答案）
  3. **依据 / 结果**（引用数据、工具结果摘要、来源说明）
  4. **下一步建议**（可执行动作或可继续追问的方向）
  5. **需要你确认的信息**（仅 `CLARIFYING` 或存在推导/歧义时出现）
  6. **置信度说明**（用文字解释高/中/低，不只放枚举值）
- **写操作结果**：明确「已执行：创建需求 REQ-...（状态：草稿）」或「未执行：需要授权/信息不足」；不得用模糊的「处理成功」掩盖未写入。
- **元信息展示**：保留置信度、证据、token/模型信息，但样式从属、不喧宾夺主；可将技术性 `steps`/`traceId` 放入可展开的「详情」中（Q-05）。

### 8.4 异常、降级与脱敏提示

- 统一错误气泡：展示「发生了什么 + 你可以怎么做 + 追踪号（traceId）」，不显示堆栈、内部类名、HTTP 原始错误体。
- 覆盖场景：L2 拦截、L1 脱敏、模型通道不可用/超时、RDMP 上游失败、工具未授权、幻觉/参数非法、429 限流、网关不可达、会话过期、达到轮次上限。
- 脱敏提示：命中 L1 时在消息中显示友好提示（如「已脱敏：手机号」），不展示原值/星号之外的映射细节；L2 拦截时提示删除敏感内容后重试，不回显原文。
- 降级标注：`degraded=true` 时保留「已降级」标签，但 `degradeReason` 使用中文可读原因；内部技术原因只写日志与 `traceId`。
- 降级不伪造成功：工具/上游失败明确「未执行任何写操作」；`mock` 通道工具调用失败清楚说明「当前为离线演示模型，暂不支持执行此操作」。

### 8.5 前端展示要求（`ChatPanel` 与 `echannel-agent-app/src/main/resources/static/index.html`）

- 气泡排版：助手回复按结构化小节/列表渲染，避免大段原始模板文本；长内容可折叠；用户消息与助手消息视觉区分。
- 步骤时间线：展示 `steps`（阶段 + 摘要 + 状态），运行中可逐条出现或回放；失败步骤高亮。
- 澄清卡片：`clarification.questions` 渲染为带字段标签的问题卡片，支持点击选项填入输入框或直接输入回答；显示已收集信息。
- 工具授权区：文案改为面向用户的「允许助手执行以下修改（默认不勾选）」+ 动作中文名（新增需求、审批需求）；去掉「默认拒绝；需配置真实模型通道」等内部开发提示；勾选状态在会话内保持清晰可见。
- 输入区：「新建会话」按钮可重置会话与消息；对话页切换视图/刷新后的会话续接按 FR-QA-11（P1）验收。
- 保留固定提示「所有回答仅供参考，不构成操作依据」（`App.vue:45`）。
- 错误/降级/成功使用区分明确的样式（错误红色、降级提示色、正常中性色）。

### 8.6 验收标准（AC-QA，可验证）

| 编号 | 验收场景 | 输入 / 前置 | 期望输出 |
|---|---|---|---|
| AC-QA-01 | 普通问答友好响应 | 新会话输入「你好，你能做什么？」 | 200、`code=0`、`status=COMPLETED`；`text` 含平台能力范围与引导；不含 `ToolNotAllowed`/`ToolCallInvalid`/`模型未选择工具`/`system-generated`/`X-User-Id` 等内部词 |
| AC-QA-02 | 多轮指代上下文 | 同一 `sessionId`：①「查询需求」②「只看高优先级」③「第一条的详情」 | ②③ 能继承①/②的上下文（或明确给出带选项的澄清）；`steps` 可见历史使用；换新 `sessionId` 不继承 |
| AC-QA-03 | 缺字段澄清 | 输入「帮我建一条需求」 | `status=CLARIFYING`；`clarification.questions` 至少含 `title`（中文标签与示例）；`text` 友好说明需补充信息；不出现「模型未选择工具」「无法判断意图」等生硬/内部文案 |
| AC-QA-04 | 澄清后槽位保持 | 接 AC-QA-03，第二轮输入「标题叫登录失败重试」 | 保留上轮已收集内容；不丢失字段；能继续规划/给出下一步（缺其他信息则追问，不报错） |
| AC-QA-05 | WRITE 授权边界 | 输入「帮我创建一条需求，标题是登录失败重试」，`allowedTools` 为空 | `status=DEGRADED`、`degraded=true`；中文提示需要授权；无 RDMP 写入；勾选授权后重试可成功创建并返回需求编号 |
| AC-QA-06 | 多轮思考步骤与用量 | 输入需要查询的工具型问题（真实模型通道） | 响应含 ≥2 个 `steps`（至少 `UNDERSTAND/PLAN` + `ACT/OBSERVE` + `ANSWER` 中两项）；`usage.completionTokens` 为实际累计；`steps` 不含私有思维链/系统提示原文 |
| AC-QA-07 | 轮次上限与收口 | `maxRounds=2` 触发未收敛场景（如连续缺字段） | 最多 2 轮；返回可读收口（已收集信息 + 待确认项）；不空转、不超时、不伪造成功 |
| AC-QA-08 | 模型不可用/超时降级 | 断开模型或配置不可用通道 | 200、`status=DEGRADED`、`degraded=true`；`degradeReason` 为中文可读提示；响应无堆栈/异常类名；日志有 traceId |
| AC-QA-09 | 脱敏提示 | 输入含 `13812345678` | 出网内容脱敏为 `138****5678`（`AUDIT` 日志仅哈希/元数据）；响应 `maskedFields`（或可读提示）说明已脱敏；不返还原手机号 |
| AC-QA-10 | L2 拦截提示 | 输入含 `secret_key=abcd12345678` | `status=DEGRADED`、`degraded=true`；可读中文提示已拦截、请删除后重试；密钥不出网、不回显；审计记 `REJECT` |
| AC-QA-11 | 429 与超时友好提示 | 连续请求触发网关 429；模拟 chat 超时 | 对话错误气泡显示「请求过于频繁，请稍后再试」/「请求超时…请稍后重试」；不显示原始 HTTP 错误体 |
| AC-QA-12 | 会话与存储兼容 | 同 `sessionId` 两轮；Redis v1 旧会话数据读取；Redis v2 往返 | 消息与槽位/状态正确保存与恢复；v1 可读；TTL/keepLast 规则保持；新会话不继承旧会话槽位 |
| AC-QA-13 | 接口向后兼容 | 旧客户端只解析 `sessionId/taskId/text/evidence/confidence/actions/usage/degraded/degradeReason` | 字段仍存在且语义不变；新增字段缺省不导致解析失败 |
| AC-QA-14 | 守门与审计无旁路 | 任意多轮/工具调用 | 所有模型调用经 `GuardedModelGateway`；`AUDIT` 日志出现对应 `ALLOW/REJECT/ERROR`；无 Raw 模型直连 |
| AC-QA-15 | 文案扫描与回归 | 对用户可见回复模板/前端对话文案执行检索；运行 `mvn -q test`、`scripts/e2e-smoke.ps1`、`scripts/smoke-rdmp.sh`、`npm run typecheck && npm run build` | 禁用术语命中为 0（开发者区豁免）；测试/冒烟/构建全部通过 |

---

## 9. 非功能需求

### 9.1 安全边界（仅内网演示）

- **无鉴权**：任何调用者可携带任意 `X-User-Id`；`reviewer` 1008 校验为防误操作软约束；前端 `localStorage` 可修改当前用户；不得公网暴露。
- **CORS**：网关 `GatewayCorsConfig` 与 rdmp `CorsConfig` 均 `allowedOriginPatterns("*")` 且 `allowCredentials(true)`（内网演示接受，禁止公网暴露）。
- **密钥不落库**：`NEWLAND_AUTH_TOKEN`、`AGNES_API_KEY`、`DASHSCOPE_API_KEY`、`RDMP_DB_PASSWORD`、`REDIS_PASSWORD` 走环境变量；`datasource.yml` 中默认密码仅本地开发默认值。
- **出网安全**：模型调用唯一入口 `GuardedModelGateway`；L2 命中拒绝；脱敏（手机号/证件/银行卡/JWT/AK/内网 IP/邮箱/私钥/Bearer）；体积上限 32768 字节；审计仅哈希与元数据。AgentScope 适配不得新增出网旁路（§7.6）。
- **输入与 SQL**：MyBatis-Flex QueryWrapper 参数化；参数校验（Bean Validation + 业务校验 1006）；无外部命令调用。
- **多轮上下文安全**：历史消息与 `qaState` 只存摘要与结构化数据，不存模型私有思维链原文；历史注入受条数/体积与守门约束；工具参数中的敏感信息不出网/不入日志原文。
- **已知弱项**：rdmp 评论/描述原样存储不脱敏（BR-10）；日志脱敏（`LogMasker` / `%mask`）只作用于 INFO/WARN/ERROR，DEBUG/TRACE 原文。

### 9.2 性能与容量

- 单机部署、演示规模；1 万条需求分页查询 < 200ms（索引 `idx_project_status` / `idx_status` / `idx_priority`）；`size` 上限 100；字典每类型 200 项上限。
- **多轮问答成本**：单次请求模型调用次数受 `maxRounds`（默认 8）与早停约束；每轮调用计入 `usage`；对话响应目标（内网演示）：普通问答 1 轮内返回；工具场景受模型通道延迟影响，前端 chat 超时 180s（`client.ts:34`），服务端单轮整体超时已统一为可配置的 180s（`agent.dialogue.timeout-seconds`，收敛 `[30,600]`）；其余通道读超时仍待统一（Q-07）。
- 截断/空内容不再以空回答成功返回：`newland` 通道读 `stop_reason`，截断时按 `retry-max-tokens` 有限重试一次（受 `retry-budget-ms` 约束），仍失败则给「回答被截断」可操作提示并记录诊断日志（`provider/model/attempt/stop/blocks/in/out/traceId`）。
- 会话历史注入条数默认 10（`history-rounds`），Redis 单值超 64KB 裁剪（保留最近 10 条）；多轮思考不无界增长上下文。
- `newland` 同步调用，读超时默认 3000000ms（需按演示/生产场景分层，见 Q-07）；网关令牌桶 capacity 10、refill 5/s（已实现，单实例进程内计数）。

### 9.3 可用性与降级

- MySQL 不可用时 rdmp 进程仍能启动（Hikari `initialization-fail-timeout=-1`），接口报错但应用不崩溃；`/actuator/health` 反映 DB 状态。
- L2 拦截/模型异常：对话返回 `degraded=true` 与**可读原因**，不泄露原文；AgentScope 异常可回退 legacy 并保持接口可用。
- 网关单点：不可用时前端统一提示并等待恢复，无本地直连兜底（V1.4 口径）。
- 429/超时：网关限流与前端 AbortController 超时兜底已实现（`http.ts:34,68-98`、`RateLimitFilter`），提示进入统一错误气泡。

### 9.4 可运维性与可观测性

- **启停**：`scripts/demo-up.ps1`（Windows）/ `scripts/demo-up.sh`（Linux/macOS/Git Bash）；`-WithWeb` / `--web` 启动前端；日志写 `logs/demo-*.log`；端口占用检查；缺 jar 自动 `mvn -q -DskipTests package`。
- **建库与重置**：`scripts/mysql/01_schema.sql`、`02_dict_init.sql`、`03_dict_item_version.sql`（03 幂等）；在途新增 `04_requirement_project_id_nullable.sql`（幂等）；测试数据重置方式为 DROP 后重跑。
- **日志**：三服务统一 `echannel-agent-common/src/main/resources/config/logging.yml` 格式（含 `[traceId]`）；`echannel-agent-common/src/main/resources/config/logback-common.xml` 控制台 + 按天/大小滚动文件（保留 14 天 / 1GB）；`%mask` 日志脱敏（`echannel-agent-config`）。
- **健康**：各服务 `/actuator/health`（网关健康聚合 `/api/v1/gateway/health` 已随 `slim-code-30` 下线）；前端运维台展示运行摘要与工具清单。
- **可观测（多轮问答）**：每次对话有 `traceId`；`steps` 记录阶段摘要与耗时；`AUDIT` 日志记录允许/拒绝/错误（只哈希与元数据）；多轮模型用量累计到 `usage`。
- **留痕**：需求历史（含历史遗留 `CALLBACK` 记录）可用于流转取证；字典项 `created_by/updated_by` 留痕；独立 AUDIT 通道未接入。
- **构建**：`mvn -q test`、`mvn -q -DskipTests package`；前端 `npm run typecheck`、`npm run build`；无 CI。
- **交付镜像**：Dockerfile 仅覆盖 app（8081），未覆盖 rdmp/gateway。

### 9.5 兼容性

JDK 21（虚拟线程启用）、Spring Boot 4.0.8、Spring Cloud 2025.1.3（Gateway Server WebMVC 5.0.x）、MySQL 8、MyBatis-Flex `mybatis-flex-spring-boot4-starter` 1.11.8、Vue 3.5 + Vite 6 + Element Plus 2.14 + TypeScript 5.7；Windows PowerShell 5.1+ 与 bash 脚本均提供。**AgentScope Java 版本待确认（Q-01）**；依赖引入须兼容 JDK 21 与 Spring Boot 4.0.8，并在内网 Maven 私服可用。

---

## 10. 现状能力对照

### 10.1 已实现/已验证矩阵

| 能力 | 状态 | 证据（关键文件/路径） |
|---|---|---|
| Agent 对话/守门/脱敏/L2 拦截/审计日志 | 已实现并验证 | `echannel-agent-app/src/main/java/com/nxch/agent/app/controller/ChatController.java`、`echannel-agent-core/src/main/java/com/nxch/agent/core/model/GuardedModelGateway.java`、`echannel-agent-core/src/main/java/com/nxch/agent/core/guard/DefaultGatekeeper.java`、`DefaultMasker.java`、`DefaultDataClassifier.java`、`Slf4jAuditLogger.java`、`scripts/e2e-smoke.ps1` |
| 模型五通道；默认 profile newland；演示 local | 已实现并验证（newland 对话已实测） | `echannel-agent-app/src/main/resources/application.yml`、`application-newland.yml`、`echannel-agent-core/src/main/java/com/nxch/agent/core/model/NewlandRawModelGateway.java`、`AgnesRawModelGateway.java`、`DashScopeRawModelGateway.java`、`OllamaRawModelGateway.java`、`MockRawModelGateway.java` |
| 工具清单（6 个：2 演示只读 + 4 RDMP 对话工具，其中 1 READ_ONLY + 3 WRITE） | 已实现（单测覆盖 4 个对话工具授权/拒绝与 2 个演示只读工具） | `echannel-agent-core/src/main/java/com/nxch/agent/core/tool/ToolRegistry.java`、`echannel-agent-core/src/main/java/com/nxch/agent/core/tool/impl/ReadConfigSnapshotTool.java`、`echannel-agent-core/src/main/java/com/nxch/agent/core/tool/impl/SummarizeLogTool.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RequirementQueryTool.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RequirementCreateTool.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RequirementApproveTool.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RequirementRejectTool.java` |
| 对话式 RDMP 工具调用（大模型整理 JSON，4 工具 + 2 个只读演示工具；WRITE 默认拒绝） | 已实现（单测覆盖 4 工具授权/拒绝）；UAT 8/8 为旧确定性路由基线（commit `1cbd41b`） | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AgentScopeDialogueRuntime.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AuthorizingAgentTool.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RdmpClient.java`、`openspec/specs/rdmp-dialogue-tool-calling/spec.md` |
| 对话记忆、字段推导与有界循环（会话历史/槽位/定向追问/真实用量） | 已实现并提交（commit `0559e82`；三轮复现场景集成测试通过；项目下线收口后 app 单测 64 项全绿，见 §10.2） | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/DialogueSlots.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/DialogueExchange.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/ToolFieldPolicy.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RdmpClient.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/session/RedisSessionStore.java`、`openspec/specs/agent-dialogue-memory-reasoning/spec.md`（原 `FieldDerivation`/`LlmToolCallPlanner`/`RequirementDialogueRuntime` 已移除，字段推导并入上述运行时实现） |
| **基于 AgentScope 的多轮思考与问答** | **未实现（V2.0 规划，见 §7）** | 当前无 AgentScope 依赖（`pom.xml` 等）；`DefaultAgentRuntime.java:17-20` 注释预留；`AgentRuntime.java:5-12` 为适配端口 |
| 多轮思考步骤/结构化澄清/友好文案 | 已实现（`agentscope-qa-runtime`：`status/steps/clarification` + 四条出口文案；`ChatControllerTest` 6 项、`AgentScopeDialogueRuntimeTest` 6 项覆盖） | `echannel-agent-core/src/main/java/com/nxch/agent/core/runtime/TurnStatus.java`、`echannel-agent-core/src/main/java/com/nxch/agent/core/runtime/Clarification.java`、`echannel-agent-core/src/main/java/com/nxch/agent/core/runtime/AgentReply.java`、`echannel-agent-app/src/main/java/com/nxch/agent/app/dto/ChatResponse.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AgentScopeDialogueRuntime.java`、`echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/UserFacingText.java`、`openspec/specs/chat-response-traceability/spec.md` |
| RDMP 需求/流转/评论/历史/统计/字典/错误码 | 已实现并验证（smoke 26/26、浏览器 18 项、UAT） | `echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/service/*.java`、`web/*Controller.java`、`scripts/smoke-rdmp.sh`、`docs/rdmp-deliverables/11.需求平台管理_浏览器测试执行报告.md` |
| 任务执行入口与审批回调 | 已下线（`openspec/changes/remove-p3-task-package`） | `POST /api/v1/tasks/run` 返回 404/`code=404`；rdmp `feign` 包已删除；`scripts/e2e-smoke.*` 第 8 段为下线断言 |
| 网关 yml 路由/StripPrefix/Trace 透传 | 已实现并验证（网关 UP、路由可用；30s 探活与 `/api/v1/gateway/health` 健康聚合已随 `slim-code-30` 下线，对应实现类不再存在） | `echannel-agent-gateway/src/main/resources/application.yml`、`echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/filter/TraceHeaderFilter.java`、`echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/config/GatewayCorsConfig.java` |
| 网关 `/routes` 与前端网关只读视图 | 已下线（commit `57b5d64` 及归档变更） | `GatewayRoutesController.java` 已删除；`echannel-agent-web/src/App.vue` 无网关视图；`openspec/specs/gateway-rate-limit/spec.md` |
| 网关 Agent 路由限流 | 已实现并提交（commit `57b5d64`） | `echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/filter/RateLimitFilter.java`、`echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/config/GatewayProps.java`、`echannel-agent-gateway/src/main/resources/application.yml`（限流参数 52-54 行）、`echannel-agent-gateway/src/test/java/com/nxch/agent/gateway/ratelimit/TokenBucketTest.java`、`echannel-agent-gateway/src/test/java/com/nxch/agent/gateway/ratelimit/RateLimitFilterTest.java`、`openspec/specs/gateway-rate-limit/spec.md` |
| 前端四视图 + 统一出口 + Element Plus | 已实现并验证（浏览器走查、控制台 0 error；运维台于 2026-12-29 接回 `/api/v1/admin` 两接口） | `echannel-agent-web/src/App.vue`（四视图）、`echannel-agent-web/src/views/*.vue`、`echannel-agent-web/src/components/ChatPanel.vue`、`echannel-agent-web/src/views/StatusView.vue`、`echannel-agent-web/src/api/http.ts`、`echannel-agent-web/src/api/rdmp.ts`、`echannel-agent-web/src/api/client.ts` |
| 前端请求超时 / 429 提示 | 已实现并提交（commit `57b5d64`） | `echannel-agent-web/src/api/http.ts:34,68-98`、`echannel-agent-web/src/api/client.ts:30-36`、`openspec/specs/web-request-timeout/spec.md` |
| 共享配置模块与日志脱敏 | 已实现（commit `9ff64fa`） | `echannel-agent-common/src/main/resources/config/datasource.yml`、`echannel-agent-common/src/main/resources/config/redis.yml`、`echannel-agent-common/src/main/resources/config/logging.yml`、`echannel-agent-common/src/main/resources/config/logback-common.xml`、`LogMasker.java`、`MaskingMessageConverter.java` |

### 10.2 已验证基线（2026-12，内网演示环境）

| 验证项 | 结果 | 证据 |
|---|---|---|
| `scripts/e2e-smoke.ps1`（app 8 段：health/summary/tools/ping/脱敏/L2/审批/任务入口下线） | 全通过（2026-12-23 复跑，第 8 段 404/`code=404`） | `scripts/e2e-smoke.ps1`；`.sh` 版同口径 |
| `scripts/smoke-rdmp.sh` | 26/26 通过（含项目接口 404/1001 断言） | `scripts/smoke-rdmp.sh` |
| 经网关端到端 25 项断言 | 通过（历史基线） | 本机执行记录（gateway 8080 + app 8081 + rdmp 8084） |
| 浏览器全视图走查（收口前基线：需求新建/提交流转/审批人审批、项目新建、字典读取与编辑弹层、状态面板） | 通过，控制台 0 error | 本机执行记录；另 `docs/rdmp-deliverables/11.需求平台管理_浏览器测试执行报告.md` 18 项 PASS；`14.UAT测试执行报告.md` 8/8 PASS（旧基线） |
| newland 对话验证（`/admin/model/ping` 返回 `newland-coding`；经网关 `/api/agent/api/v1/chat` 两轮同会话成功；**项目下线前（6 工具）历史冒烟 13 项**通过） | 通过（历史基线） | `docs/rdmp-deliverables/14.UAT测试执行报告.md` §7；`NewlandRawModelGateway.java`、`RequirementDialogueRuntime.java` |
| 单元测试 | 测试类存在（core/model/app/rdmp/gateway/config）；`docs/ARCHITECTURE.md` 记录 2026-12-12 `mvn -q test` 全绿；本轮 `remove-project-management` 收口后 app 64 项、rdmp 16 项、core/model/config 全绿 | `*/src/test/**`、commit 记录 |
| 网关限流与前端超时 | 已有单测 `RateLimitFilterTest`、`TokenBucketTest`；`openspec/changes/archive/2026-12-22-remove-gateway-view-agent-rate-limit/tasks.md` 勾选完成 | `echannel-agent-gateway/src/test/**`、`echannel-agent-web/src/api/http.ts` |
| **V2.0 新增：多轮思考问答（§7/§8）** | **未开始实施，待开发后按 §8.6 验收** | 本规格 §7.7、§8.6 |

### 10.3 工作区在途状态（重要，勿与基线混淆）

- **git HEAD**：`0559e82`（「功能优化：新增对话提交需求、项目」）。
- **当前工作区**：`remove-project-management` 与 `remove-p3-task-package` 两个变更的实施改动（rdmp/app/core/web/scripts/文档/README）尚未提交，明细见本节末条与 `git status`。
- **已收口并归档的 OpenSpec 变更**（仅作行为规格与现状参考，不作为产品需求）：
  - `openspec/changes/archive/2026-12-22-remove-gateway-view-agent-rate-limit/`：网关只读视图/`/routes` 摘除、Agent 令牌桶限流、前端请求超时（commits `57b5d64`、`4229163` 等）。
  - `openspec/changes/archive/2026-12-22-chat-rdmp-tool-calling/`：6 工具目录、必经大模型 JSON、WRITE 默认拒绝（commit 系列 `cb8664f`、`0559e82` 等）。
  - `openspec/changes/archive/2026-12-22-agent-dialogue-memory-reasoning/`：会话记忆、槽位、字段推导、有界循环、Redis v2（commit `0559e82`）。
- **变更 `openspec/changes/remove-project-management`**（需求平铺，实施完成、待归档）：
  - **后端（rdmp）**：删除 `ProjectController`/`ProjectDtos`/`ProjectService`/`ReqProject`/`ReqProjectMapper`；需求实体与 DTO 去 `projectId`；分页去项目过滤；统计改全局 8 状态；`DictService` 去 `PROJECT_STATUS` 引用扫描；`PROJECT_STATUS` 字典下线（`02_dict_init.sql` + `04_requirement_project_id_nullable.sql` 幂等清理）。
  - **app**：删除 3 个项目工具与 `ProjectToolsTest`；`LlmToolCallPlanner` 目录 6→3；`FieldDerivation` 去 `projectCode` 生成；运行时去「编码重复→重试生成」分支（等价单轮规划）；`RdmpClient`/`RdmpDtos`/`RequirementQueryTool` 去项目方法、类型与入参；`static/index.html` 授权勾选 4→2。
  - **前端**：删除 `ProjectsView.vue` 与顶栏入口（四视图）；`echannel-agent-web/src/api/rdmp.ts` 去项目函数/类型与 `projectId`；`RequirementsView.vue` 去项目列/下拉/过滤/统计入参；`store.ts` 去 1003/1004 文案；`ChatPanel.vue` 授权勾选 2 项。
  - **验证**：冒烟 `smoke-rdmp.sh` 26/26（含四项目路径 404/1001）；`mvn -o -pl echannel-agent-app -am clean test`（app 64 项）与 `mvn -o -pl echannel-agent-rdmp -am clean test`（rdmp 16 项）全绿；`npm run typecheck && npm run build` 通过；库侧 01→02→03→04 在空库与演示库均幂等通过。
- **变更 `openspec/changes/archive/2026-12-24-remove-p3-task-package`**（多 Agent 任务包与审批回调整体下线，2026-12-24 已归档，主规格已同步）：
  - **app/core**：删除 `app/p3` 8 个类（目录已随 `remove-p3-task-package` 移出仓库）、`app/web/TaskRunResponse`（已删除）与 5 个测试类；删除 core `TaskPackage`；`GlobalExceptionHandler` 新增未匹配路由 → 404 + `code=404`。
  - **rdmp**：删除 `feign` 包 5 个类、`RequirementService` 回调触发与构造参数、`@EnableFeignClients`、openfeign 依赖、`spring.cloud.openfeign` 与 `agent.app.*` 配置；新增 `RequirementApprovalWithoutCallbackTest`。
  - **脚本/文档**：`scripts/e2e-smoke.ps1/.sh` 第 8 段改为 404 断言；删除 `docs/P3-协作框架执行方案.md`，同步 `README.md`、`docs/ARCHITECTURE.md`、`docs/需求平台管理-功能需求文档.md`、`docs/rdmp-deliverables/12.*`。
  - **验证**：`e2e-smoke.ps1` 8 段、`e2e-smoke.sh` 8 段、`smoke-rdmp.sh` 26/26 全通过；rdmp 单测 18 项全绿。
- **`openspec/specs/` 主规格已同步**：`agent-dialogue-memory-reasoning`、`rdmp-dialogue-tool-calling`、`gateway-rate-limit`、`web-request-timeout`（行为规格）。
- **工作区未提交改动摘要（`git status --short`）**：项目下线涉及的 rdmp（删 `ProjectController`/`ProjectDtos`/`ProjectService`/`ReqProject`/`ReqProjectMapper`，改需求 DTO/服务/统计/字典扫描与测试）、app（删 3 个项目工具与 `ProjectToolsTest`，改 `LlmToolCallPlanner`/`FieldDerivation`/`RequirementDialogueRuntime`/`RdmpClient`/`RdmpDtos`/`RequirementQueryTool`/`ToolFieldPolicy`/`RequirementIntentRouter`/静态页/测试）、web（删 `ProjectsView.vue`，改 `App.vue`/`echannel-agent-web/src/api/rdmp.ts`/`RequirementsView.vue`/`store.ts`/`ChatPanel.vue`）、`scripts/mysql/02_dict_init.sql`、`scripts/mysql/04_requirement_project_id_nullable.sql`、`scripts/smoke-rdmp.sh`、`scripts/demo-up.ps1`、`docs/rdmp-deliverables/*`、`docs/需求平台管理-功能需求文档.md`、`README.md`、`openspec/changes/remove-project-management/*` 与新增 `openspec/changes/remove-project-management/specs/rdmp-dialogue-tool-calling/`。当前无 `SummarizeLogTool` 占位改动、无测试删除项（Q-08 关闭）。
- **本规格（V2.0）修改范围**：仅 `spec.md`；工作区另含上述 `remove-project-management` 代码/文档改动（由该变更实施产出，尚未提交）；§7（AgentScope 多轮思考问答）与 §8（友好度优化）的代码尚未实施，现有行为以 §10.1/§10.4 为准。

### 10.4 已知边界与缺失（如实记录）

- **安全边界**：无鉴权；`X-User-Id` 可伪造；1008 审批人软约束；前端 `localStorage['rdmp.userId']` 可改；网关与 rdmp CORS 全放行且 `allowCredentials(true)`；仅限内网。
- **模型客户端超时**：DashScope / Ollama / Agnes 裸 `RestClient.builder().build()` 无显式超时；newland 读超时默认 3000000ms（约 50 分钟）；外部挂起可能耗尽线程。前端 `http.ts` 默认 60s、chat 180s 可兜底（`client.ts:34`）。
- **Agent 运行时**：
  - `DefaultAgentRuntime` 单轮占位，未接 ReAct / AgentScope；固定 SYSTEM_PROMPT（排障助手四段式，含平台定位偏差）；`Confidence` 固定 `MEDIUM`；未把历史会话消息传入模型（`DefaultAgentRuntime.java:17-69`）。
  - 对话主路径已换成 `AgentScopeDialogueRuntime`（`ReActAgent` + `AgentScopeModelAdapter`），会话历史与工具入参槽位仍由 `SessionStore`/`DialogueSlots` 承载；模型 `tool=null` 且有文本时直接自然回答（P-02 已关闭）。
  - `RequirementIntentRouter` 类与其测试仍在代码中（`RequirementIntentRouter.java`、`RequirementIntentRouterTest.java`），未参与当前工具调用路径（遗留）。
  - 响应不含 `steps`/`clarification`/`status` 等结构化字段（`ChatResponse.java:10-20`）；用户可见文本含内部术语（P-04）。
  - 会话写入时序与注释不一致：控制器调用前只 append 未 save（`ChatController.java:47-49,60-64`），运行时再次 `load` 读到上一轮历史；规划器按内容去重当前输入（`LlmToolCallPlanner.java:127-140`）。
  - 前端 `ChatPanel` 的 `sessionId`/消息为组件内存态（`ChatPanel.vue:15-17,72-75`），`App.vue` 用 `v-if` 切换视图（`App.vue:48-60`），切换即丢失上下文（P-07）。
  - 任务包串行扇出、无降级回退；无 30 条评测样本。
- **AgentScope**：尚未引入依赖与适配器；版本/坐标/内网私服可得性待确认（Q-01）。
- **持久化/审计**：审计仅 `AUDIT` logger 未落库；脱敏无可逆映射表；审批仅内存态（重启丢失）；会话默认内存。
- **RDMP 细节**：需求/评论无删除接口（测试数据残留演示库；smoke 用 `SMOKE_` 前缀与递增编号避免撞唯一键）；创建无幂等键；编号允许跳号；需求详情未下发 `editable` 标记（前端按 status 判断终态）；需求页关键词仅匹配 title，但占位符写「标题/编码」（UAT-7）；前端 approve/reject 按钮仅在 `reviewer` 非空且等于当前用户时显示（`reviewer` 为空时后端兜底允许非 reporter 审批，但前端不显示按钮）；字典无独立审计通道（Q6 不接）；优先级分布、评论删除未实现（P2）。
- **对话式 RDMP 工具调用**：所有工具调用必经大模型输出 JSON（经守门/审计），默认 `mock` 通道不产出 JSON，须配置真实模型通道；前端提供 2 个 WRITE 工具授权勾选（默认全不勾选），未授权写操作返回 `ToolNotAllowed / 授权`（原始内部原因，V2.0 要求转换为友好文案）；项目归档冻结语义与项目管理能力已随 `remove-project-management` 下线。
- **工作区未提交项**：`remove-project-management` 的改动（见 §10.3）尚未提交；`SummarizeLogTool.description()` 曾出现的占位改动已不存在（Q-08 关闭）。
- **工程保障**：Dockerfile 仅覆盖 app（未覆盖 rdmp/gateway，离线依赖步骤也未含 config/rdmp/gateway 的 pom）；无 CI（无 `.github` / `.gitlab-ci.yml`）；前端 `package.json` 无 `test` / `lint` 脚本；rdmp 服务层缺单元测试（仅 ErrorMapping / ApiResponseAndTrace / TransitionAction 测试）；`docs/ARCHITECTURE.md` 未同步 rdmp/gateway/config 与新增工具/视图；`README.md` 模块表未列 `echannel-agent-config`；文档口径存在小冲突（`docs/rdmp-deliverables/11.需求平台管理_决策记录.md` 记 Q6 本期不接 AUDIT，而 `.workbuddy/memory/2026-12-13.md` 写接入；以决策记录与代码事实为准：未接——该冲突属工程笔记问题，不构成产品需求）。
- **测试数据**：`rdmpdb` 中可能残留 `SMOKE_*` 需求、`UITEST-1213`、`REQ-20261213-0018`、`REQ-20261220-0001`（id=34，REVIEWING v2）等；演示前可 DROP 重建或保留。
- **网关**：单点（无高可用）；令牌桶单机进程内（多实例时阈值变为 N×）；`pingRdmp` 与 `/health` 聚合的消费者关系待清理（历史待办）；`/routes` 与 `/health/{id}` 已下线。

---

## 11. 风险与假设

### 11.1 风险

| 编号 | 风险 | 影响 | 等级 | 应对 |
|---|---|---|---|---|
| R-01 | 无鉴权 + `X-User-Id` 可伪造 + 前端 localStorage 可改身份 | 任意操作/越权审批可被误触发 | 高（仅演示可接受） | 明确仅内网；演示前声明「软约束、非安全边界」；禁止公网暴露 |
| R-02 | CORS 全放行且 `allowCredentials(true)` | 任意站点可带凭据访问本地接口 | 高（仅内网） | 仅内网演示；收紧 CORS 列入后续 |
| R-03 | 审批 `ConcurrentHashMap` + check-then-set 竞态 | 并发可双批准/状态错乱 | 中 | 演示单线程操作；后续 CAS/加锁并落库 |
| R-04 | 模型客户端超时不一致（newland 50 分钟、DashScope/Ollama/Agnes 无超时） | 上游挂起耗尽线程/请求无限等待 | 中 | 统一超时（Q-07）；前端 chat 180s 超时已兜底 |
| R-05 | ~~`remove-project-management` 在途未收口~~（**已收口**） | 项目能力下线后演示口径统一为 3 工具/四视图/全局统计 | — | 已随本变更下线，§6/§7 口径已同步 |
| R-06 | 网关单点 + 前端无直连兜底 | 网关进程异常时全部页面不可用 | 中 | `demo-up` 快速重启；演示机保持进程存活 |
| R-07 | ~~审批回调依赖 app 与 Feign 超时~~（**已消除**） | 任务包与回调整体下线，审批只做本地流转 | — | 已随 `remove-p3-task-package` 下线 |
| R-08 | 对话写工具默认拒绝 + 工具调用必经大模型 JSON + 依赖真实模型通道 + 多轮澄清口径变更 | 未勾选授权时 2 个 WRITE 工具被拒；`mock` 通道不产出 JSON，工具调用降级；模型幻觉/参数不合法直接拒绝 | 中 | 用户在对话页按需勾选 2 个 WRITE 工具授权（默认不勾选）；演示/使用配置真实模型通道；写操作也可继续走需求页；V2.0 将内部原因改为友好文案 |
| R-09 | Dockerfile 仅覆盖 app、无 CI、前端无 test/lint、rdmp 服务层缺单测 | 交付依赖本地脚本与人工验证，回归风险高 | 中 | 本轮用 `demo-up` + 冒烟脚本；后续补 Docker/CI/测试 |
| R-10 | 文档漂移（ARCHITECTURE 未同步 rdmp/gateway/config；Q6 口径冲突） | 接手者误判现状 | 中 | 以源码/本规格为准；后续同步 ARCHITECTURE 与决策记录 |
| R-11 | 审计仅日志；脱敏不可逆；审批内存态 | 重启丢状态；审计无法追溯 | 中 | 演示口径如实说明边界；列为后续迭代 |
| R-12 | 测试数据无删除接口、演示库残留 UAT/smoke 数据 | 演示列表混入历史数据 | 低 | 演示前 DROP `rdmpdb` 重跑 01/02/03/04；或使用独立演示库 |
| R-13 | newland 内部端点（``，见 `application.yml:51`）与 token 依赖内网可达 | 真模型模式不可用 | 中 | 提前验证 token/网络；失败时切 `local` 离线演示 |
| R-14 | 单机令牌桶不跨实例；429 code 4290 未加入前端 errorText 映射 | 多实例阈值失真；429 依赖 message 文案展示 | 低 | 单实例演示；后续分布式限流；前端可补映射 |
| R-15 | 需求页关键词占位符与后端仅匹配 title 不一致 | 用户按编码搜索得到 0 条（UAT-7） | 低 | 演示时用标题搜索；后续修正占位符或扩展后端匹配 |
| R-16 | AgentScope 依赖不可得/版本与 Spring Boot 4.0.8、JDK 21 不兼容或 API 变动 | 多轮思考问答无法按期落地 | 高 | 先做依赖与最小调用 API spike（Q-01）；保留 `DefaultAgentRuntime` 降级与运行时开关；必要时按端口自研有界循环作为过渡（不伪造 AgentScope 已完成） |
| R-17 | 多轮思考导致模型调用次数/延迟/成本上升 | 对话变慢、超时或触发 429 | 中 | `maxRounds` 上限 + 早停 + 历史条数限制 + `steps` 进度反馈；评估并统一模型超时（Q-07）；网关限流已兜底 |
| R-18 | 多轮上下文/GUI 状态携带敏感信息或历史膨胀 | 脱敏失败/上下文超限/隐私风险 | 中 | 所有模型调用经守门；历史只取最近 N 条；不保存私有思维链原文；`maskedFields` 只报类别不报原值；Redis 64KB 裁剪 |
| R-19 | 工作区未提交改动范围较大（项目下线涉及 rdmp/app/web/scripts/文档/README） | 误提交或漏同步回归 | 低 | 提交前逐项 review；实施方已记录 app 64 项、rdmp 16 项、`smoke-rdmp.sh` 26/26、`npm run typecheck && npm run build` 与迁移脚本幂等验证通过；演示前复跑冒烟 |

### 11.2 假设

- 演示环境为可信内网，观众理解无鉴权与软约束边界；不会将端口暴露公网。
- 演示机已安装 JDK 21、Maven、MySQL 8（`rdmpdb` 可按脚本初始化）；端口 8080/8081/8084/5173 空闲；`-WithWeb` 前已执行 `npm install`（Node/npm 可用）。
- 使用 `newland` 时 `NEWLAND_AUTH_TOKEN` 已通过环境变量提供且内网可达 ``；否则使用 `local`。
- 演示数据从空库或已知初始库开始；允许 DROP 重建。
- 单机单实例运行网关，令牌桶进程内即「全局」；`remove-project-management` 已收口（Q-04）。
- AgentScope Java 可在内网 Maven 私服获取并兼容 JDK 21 + Spring Boot 4.0.8（待 Q-01 验证）；若不可得，保留 port 适配设计并评估替代路径。
- 本规格以仓库 HEAD `0559e82` + 工作区现状为事实基准；后续提交变更需同步更新 §10/§11。

---

## 12. 后续迭代建议（分优先级）

### 12.1 演示前 / 立即（P0）

1. **落地 V2.0 多轮思考问答（§7）**：完成 AgentScope 依赖/API spike（Q-01）→ 实现 `AgentRuntime` 适配器与多轮循环 → 工具/会话/记忆/授权适配 → `steps/clarification/status` 响应字段 → 前端步骤与澄清展示；保留 legacy 开关与降级。
2. **落地 V2.0 友好度优化（§8）**：替换 `DefaultAgentRuntime` 系统提示与 `RequirementDialogueRuntime` 回复模板/内部术语；前端空状态/输入提示/工具授权文案；`degradeReason` 映射为可读中文；按 §8.6 逐条验收。
3. **提交并复核项目下线改动（Q-04/Q-08）**：`remove-project-management` 收口改动位于工作区且待提交，提交前逐项 review 并确认验证记录（app 64 项、rdmp 16 项、`smoke-rdmp.sh` 26/26、`npm run typecheck && npm run build`、01→02→03→04 幂等）；Q-08 已关闭（`SummarizeLogTool` 描述已恢复、测试已重写）。
4. **`remove-project-management` 已收口（Q-04）**：项目接口/工具/前端视图/字典已下线，§6.2 与 §7 工具目录已同步为 3 个需求工具、四视图、全局统计。
5. **文档同步**：更新 `README.md`（删悬空方案引用、模块表补 `echannel-agent-config`、工具数 5、AgentScope 接入计划）、`docs/ARCHITECTURE.md`（补 rdmp/gateway/config/Vue 四视图/新工具/AgentScope 适配）。
6. **模型超时与稳定性**：统一模型客户端超时（Q-07）；评估 newland 默认 3000000ms 分层配置；演示前验证网关限流与前端超时。
7. **演示数据治理**：提供演示库重置步骤（DROP + 01/02/03/04）；确认 UAT/smoke 数据是否清理。

### 12.2 演示后短期（P1）

- 多轮问答增强：SSE 流式输出（若 Q-02 确认）、思考步骤持久化与历史回放、会话续接（FR-QA-11）、更多澄清选项交互。
- 审批状态机原子化（CAS/锁）并落库、消息通知；审计落库（含字典变更 AUDIT 通道，按 Q6 决策修订）；脱敏可逆映射表。
- 对话式 RDMP 工具调用：按需支持 `reject`/`rework` 等流转动作；为真实模型通道增加结构化输出评测样本。
- 工程保障：Dockerfile 覆盖 rdmp/gateway（或统一多服务镜像/编排）；补 CI（`mvn test` + `npm run typecheck/build` + 冒烟脚本）；前端 test/lint；rdmp 服务层单元测试；网关限流 / 前端超时测试与联调证据。
- 网关：多实例/分布式限流（Redis/Bucket4j）、高可用、真鉴权/熔断；接口面最终文档化。

### 12.3 中长期（P2）

- 需求/评论删除接口（Q5 允许删除终态需求；逻辑删除 + 恢复）、优先级分布（F02）、评论删除（D03）。
- 需求创建幂等键（Idempotency-Key）；编号连续性优化（如需，需权衡事务）。
- 真鉴权/RBAC 替换 `X-User-Id` 软约束（含前端身份管理）；CORS 收紧；审批/字典/需求完整审计查询。
- 消息通知/@提醒/附件；可配置工作流（如业务需要，突破当前非目标）；字典同义项去重治理。
- 多轮问答：跨会话长期记忆/向量检索、多模态输入、评测基准与自动回归。

---

## 13. 待确认问题

| 编号 | 问题 | 影响 | 建议 / 默认 |
|---|---|---|---|
| Q-01 | AgentScope Java 的具体版本、Maven 坐标与内网私服可得性？是否支持 JDK 21 + Spring Boot 4.0.8？ | 决定 §7 能否按框架落地及适配层 API 设计 | 实施前做最小 API spike（依赖拉取 + 模型调用 + 工具调用 + 会话记忆），确认后再写代码；禁止凭空假设版本/API |
| Q-02 | 多轮思考问答本期是否必须交付 SSE 流式输出？ | 影响前端展示方式与接口面（新增 `/chat/stream`） | 建议 P0 用同步响应 `steps` + 前端阶段/步骤展示验收；SSE 列 P1（技术可行后补） |
| Q-03 | 多轮问答允许调用的工具范围：仅 3 个需求工具，还是包含 2 个只读演示工具？ | 影响提示词目录、授权勾选与演示脚本 | 已定：对话目录白名单为 3 个需求工具（项目工具已下线），演示只读工具仅状态页展示 |
| Q-04 | `openspec/changes/remove-project-management`（需求平铺）是否在本次演示前收口？ | 决定 6 工具/项目视图/项目接口/1003/1004 是否保留；影响 §6.2 与 §7 验收口径 | **已决议收口**：项目能力整体下线（工具目录 3 个、项目四接口 404/1001、1003/1004 退役），本规格已同步 |
| Q-05 | 面向用户对话是否展示元信息（步骤、置信度、token/模型、evidence、traceId）及写操作确认交互形态？ | 影响 `ChatPanel` 信息密度与「写操作前确认」实现 | 建议保留步骤与置信度，token/model/traceId 放入可展开详情；写操作在 `ANSWER` 或 `clarification` 中明确参数后执行 |
| Q-06 | 运行时默认策略：`agent.runtime.type` 默认 `agentscope` 还是 `legacy`？降级/回退阈值如何定义？ | 影响演示默认体验与稳定性 | 建议演示验证通过后默认 `agentscope`，验证前默认 `legacy` 可切换；异常自动回退并记录日志 |
| Q-07 | 模型超时是否统一？newland 默认 3000000ms 是否按对话场景降为 60-180s？ | 影响请求挂起、线程占用与多轮问答体验 | **部分已解决**：对话整轮超时统一为 `agent.dialogue.timeout-seconds`（默认 180，收敛 `[30,600]`，与前端 chat 180s 对齐）；newland 单次读超时仍为 3000000ms（由重试预算 90s 与整轮 180s 双重兜底）；DashScope/Ollama/Agnes 仍无显式超时，待统一 |
| Q-08 | 工作区两处未提交改动是否误操作：`SummarizeLogTool.description()` 被改为「对需求信息摘要：XXX」；`RequirementDialogueRuntimeTest.java` 被删除？ | 影响工具描述正确性与回归测试覆盖 | **已关闭**：工具描述现为原日志摘要（工作区无该改动）；`RequirementDialogueRuntimeTest` 已按需求维度重写并全绿 |
| Q-09 | 演示数据库是否每次从空库开始并可重建？是否接受测试数据留在演示库？ | 影响演示数据准备与清理脚本 | 建议提供 DROP + 01/02/03/04 的重置步骤，演示前人工确认执行 |
| Q-10 | 是否需要在本次交付中补齐 Docker 构建对 rdmp/gateway 的支持，或继续以本地 `demo-up` 脚本为准？ | 影响交付形态与运维文档 | 建议内网演示以 `demo-up` 为准；Docker 补齐放 P1 |
| Q-11 | 安全边界是否仅限内网并由演示方确认网络隔离（无鉴权 + CORS 全放行 + allowCredentials）？ | 若误暴露公网风险高 | 建议演示前书面确认仅内网、不暴露公网；后续迭代再收紧 |

---

## 14. 与既有文档的对应关系

| 文档/路径 | 性质 | 与本规格的关系 | 处置/同步建议 |
|---|---|---|---|
| `README.md` | 对外说明（模块/启动/接口） | 与 §2、§4、§5、§6 对应；工作区已随项目下线同步部分内容；仍需同步 AgentScope 规划、工具数（5）、四视图、删除悬空方案引用（`:5` 引用的 `AgentScope-Java-落地方案-v2.0.md`、`P0-启动清单.md` 在仓库中不存在） | 后续同步；本次不修改 |
| `docs/ARCHITECTURE.md` | 当前实现架构说明（生成于 2026-12-12，已滞后） | 对应 §5/§10 的架构事实；未覆盖 rdmp/gateway/config/前端四视图/新工具/AgentScope 适配 | 后续补全；以源码与本规格 §10 为准 |
| `docs/需求平台管理-功能需求文档.md`（RDMP-FRD-001 V1.4） | RDMP 产品需求 | 与 §6.2 FR-RD 对应；其中 `:8`「作为 `.ai-collab` 任务卡契约输入」、`:57`「与 `.ai-collab` 任务卡双向同步」属工程流程描述 | 建议清理内部工程术语（见附录 A）；RDMP 需求与代码对齐 |
| `docs/rdmp-deliverables/`（1~14 号文档） | 需求平台交付物（需求/设计/验证/测试/验收） | 作 §10.2 验证证据；其中 `11.需求平台管理_决策记录.md` 的 Q6 与工作记忆冲突属工程笔记 | 作为验证参考；决策冲突以决策记录与代码为准（未接 AUDIT） |
| `openspec/specs/*`（`rdmp-dialogue-tool-calling`、`agent-dialogue-memory-reasoning`、`gateway-rate-limit`、`web-request-timeout`） | 行为规格（增量） | 与 §6.1/§6.3/§6.4、§7.3~§7.6 对应；本规格 §7 为 V2.0 新增需求，实施时需新增/同步问答能力的行为规格 | 实施同步；本次不改 |
| `openspec/changes/remove-project-management` | 已实施变更（待归档） | 项目能力下线后 §6.2/§7 口径的来源 | 归档后同步主规格 |
| `openspec/changes/archive/2026-12-24-remove-p3-task-package` | 已归档变更 | 任务包与审批回调下线后 §6.1/§6.2/§10 口径的来源 | 已同步主规格 `rdmp-requirement-management` |
| `docs/AI协作治理框架-实施方案.md` | 内部工程协作方案 | **不属于产品能力**；原 V1.0 将其作为演示目标与验收内容，V2.0 已移除 | 建议移出产品文档体系/归档到工程目录，不纳入产品验收（附录 A） |
| `docs/P3-协作框架执行方案.md` | 内部工程执行计划（**已随 V2.2 删除**） | 非产品需求；所述任务包能力已整体下线 | 文件已删除，仅保留本条记录说明处置结果 |
| `docs/需求平台管理_可行性审核报告.md` | 内部评审报告 | 非产品需求；评审结论/阻塞项不构成产品规格 | 归档，不纳入产品验收 |
| `docs/项目运行测试方案.md` | 内部测试执行方案 | 非产品需求；测试分层/命令可作工程参考 | 归档为测试参考，不纳入产品验收 |
| `.ai-collab/`、`openspec/` 目录 | 工程协作/变更流程资产 | 非产品能力；V2.0 已删除 FR-CO 协作治理章节 | 保留在工程仓库，不写入产品需求 |
| `scripts/e2e-smoke.ps1`、`scripts/smoke-rdmp.sh` | 验证基线脚本 | 对应 §2.4、§8.6 验收执行 | 保留并建议补多轮问答冒烟 |
| `docs/rdmp-deliverables/11.需求平台管理_决策记录.md` | RDMP 决策记录 | 对应 §10.4 Q6 口径（本期不接独立 AUDIT） | 以决策记录与代码为准 |

---

## 附录 A：平台定位校准记录（V2.0）

> 目的：记录 V2.0 针对「电子渠道 Agent 能力底座（内网演示）」定位所做的清理与依据。A.1 为已在 `spec.md` 中移除/改写的内容；A.2 为仓库其他位置发现的不符合项与建议（**本次未修改这些文件**，仅提出清理建议）。

### A.1 已在 `spec.md` 中移除/改写

| 序号 | 原位置（V1.0） | 原描述/问题 | 判定依据 | V2.0 处理 |
|---|---|---|---|---|
| 1 | 原 §2.3 第 6 条 | 「AI 协作治理可落地：`.ai-collab` 四角色、S/M/L 档位、门禁体系、任务四件套；`openspec` 变更流程在途验证」 | 属研发协作/变更流程，不是「电子渠道 Agent 能力底座」的产品能力 | 删除，替换为「多轮思考与问答友好可用（本期重点）」 |
| 2 | 原 §4.1 In Scope | 「AI 协作治理：`.ai-collab` 四角色、S/M/L 档位、门禁流水线、任务四件套；`openspec` 变更流程」 | 同上 | 删除；改为工程资料说明（§2.2、§14） |
| 3 | 原 §6.5 协作治理（FR-CO-01~05） | 四角色契约、S/M/L 档位、门禁流水线、任务四件套、OpenSpec 变更工作流 | 产品需求清单不应包含研发流程/门禁 | 整节删除 |
| 4 | 原 §8.1 现状矩阵 | 「AI 协作治理（四角色 / S-M-L / 门禁 / 四件套）」「OpenSpec 变更流程」两行 | 同上 | 删除 |
| 5 | 原 §8.3 工作区在途状态 | 以 openspec 变更/门禁/任务卡描述在途状态（且部分事实已过期） | 现状应描述产品/代码事实而非工程流程 | 重写为 §10.3（已归档 vs 已实施待提交 `remove-project-management` vs 工作区未提交项） |
| 6 | 原 §9.1 R-05 / R-09 | 「演示前完成 openspec 前端收口或回退…；提交前跑门禁」「…依赖本地脚本与人工验证」 | 门禁/openspec 属工程流程；且网关视图、项目下线变更均已收口 | R-05 记为已收口（原在途风险关闭）；R-09 保留工程保障事实但去门禁表述 |
| 7 | 原 §10.1 第 1 条 | 「完成 `openspec/changes/remove-gateway-view-agent-rate-limit` 前端侧…运行门禁 `run_all.py`」 | 已收口归档（commit `57b5d64`/`4229163`）；门禁非产品事项 | 删除/更新为当前 P0 建议（AgentScope 落地、友好度改造、提交项目下线改动等） |
| 8 | 原 §11 Q-01、Q-07 | Q-01 问 openspec 变更是否收口；Q-07 问决策记录与 `.workbuddy` 记忆冲突 | Q-01 已随变更归档解决；Q-07 属工程笔记冲突，非产品决策 | 删除；必要问题按当前事实重编为 §13 |
| 9 | 原 §2.1/§2.3 相关措辞 | 「P3 协作框架」「协作治理」等把工程方案当产品能力 | 平台定位为 Agent 能力底座；原「多 Agent 任务包执行与判分」能力已于 V2.2 下线（`remove-p3-task-package`） | V2.0 统一改为「多 Agent 任务包执行与判分」；V2.2 从能力清单与 §6.1 移除 |
| 10 | 原 §1 主要来源与引用 | `.ai-collab/*`、`openspec/changes/remove-gateway-view-agent-rate-limit/*` 作为产品规格来源 | 来源应为源码/产品文档/行为规格 | 更新 §1 主要来源；`openspec` 仅作行为规格对照（§14） |
| 11 | 原 §3.2/§4.1/§5.1/§6.3/§6.4/§8.3 等过时事实 | V1.0 六视图含网关只读页、限流与前端超时「在途」、对话记忆「在途未提交」、工具数 5 个等 | 当前代码（commit `0559e82`、`57b5d64` 与工作区 `remove-project-management` 收口后）：网关/项目视图先后下线（前端四视图）、注册工具 5 个（对话 3 工具）、限流/超时已实现、对话记忆已提交 | 按当前事实校正（见 §6、§10） |
| 12 | 原 §11 R-13 | newland 端点写为 ``，与配置 `` 不一致 | `application.yml:51`、`AgentProperties.java:203` | 统一为 `` |

### A.2 仓库其他位置发现的不符合项（本次不修改文件，建议处理）

| 序号 | 位置 | 发现的问题 | 定位判定依据 | 建议处理 |
|---|---|---|---|---|
| 1 | `docs/AI协作治理框架-实施方案.md`（全文，如 `:1-4` 标题与状态、`:8-12` 目标、`:42-80` 角色/协作协议） | 内容为「AI 项目管理协作框架」实施契约（AGENTS.md/CODING_STANDARDS/任务角色/门禁），是研发协作方案 | 非产品能力；平台定位为电子渠道 Agent 能力底座 | 移出产品文档集/归档到工程协作目录；不作为产品需求或验收依据 |
| 2 | `docs/P3-协作框架执行方案.md`（`:1-5`、`:17-46` 阶段计划、`:71-80` 判分规则） | 内部执行计划/施工方案（含基线命令、分阶段改造计划） | 非产品需求；所述任务包能力已于 V2.2 下线 | **已删除**（`remove-p3-task-package`），不再作为工程记录保留 |
| 3 | `docs/需求平台管理_可行性审核报告.md`（`:1-11` 审核结论「有条件可行」、`:61-80` 阻塞项 BLK-01/02） | 内部评审报告与其结论，非产品需求；部分结论基于历史 V1.2 版本 | 内部评审记录，不是产品能力/规格 | 归档到评审记录；不作为产品验收依据 |
| 4 | `docs/项目运行测试方案.md`（`:1-5`、`:9-19` 测试分层/用例数） | 内部测试执行方案（含具体测试类计数，已滞后于当前代码） | 工程测试文档，不是产品需求 | 归档为工程测试参考；产品验收以本规格 §8.6 与脚本为准 |
| 5 | `README.md:5` | 「对应方案：`AgentScope-Java-落地方案-v2.0.md` 与 `P0-启动清单.md`」——仓库中不存在这两个文件（悬空引用） | 引用不存在的内部方案，且与当前实现/规划不一致 | 删除该引用或改为指向实际文档；补充 V2.0 的 AgentScope 接入计划 |
| 6 | `README.md:201,205`；`docs/ARCHITECTURE.md:10,147,160` | 描述「AgentScope 适配未接入 / 尚未实现」与 ARCHITECTURE 滞后（未含 rdmp/gateway/config、前端四视图、5 工具） | 与当前代码和 V2.0 规划不一致 | 同步为「V2.0 规划接入 AgentScope」并补齐模块/工具/视图现状 |
| 7 | `docs/需求平台管理-功能需求文档.md:8`（「评审通过后作为 `.ai-collab` 任务卡契约输入」）、`:57`（「不做与 `.ai-collab` markdown 任务卡的双向同步」）、`:41`（「轻量 TAPD 风格」） | 把内部工程协作流程/外部产品对标写进产品需求文档 | 平台定位与产品文档口径不符 | 建议改为产品化表述（如「需求流程管理」），移除 `.ai-collab` 术语 |
| 8 | `DefaultAgentRuntime.java:26` | 系统提示「你是宁夏移动电渠的排障助手，只能依据给定材料回答…」 | 将平台定位窄化为「排障助手」；且四段式模板生硬 | 按 §7.6 改为「电子渠道 Agent 能力底座演示助手」提示词与友好结构 |
| 9 | `RequirementDialogueRuntime.java:103,105,155,157,165,247-249,270-274,290` | 用户可见文本暴露 `ToolNotAllowed / 授权`、`ToolCallInvalid / 参数`、`X-User-Id`、`system-generated`；evidence source `rdmp_dialogue`（`:280`） | 内部术语/实现细节不应面向用户 | 按 §8.1 映射为友好中文；内部原因仅写日志/traceId |
| 10 | `echannel-agent-web/src/components/ChatPanel.vue:100,122,134,141,145` | 空状态示例为排障场景；`degradeReason` 原样展示；加载仅「推理中…」；输入 placeholder 偏排障；授权说明「默认拒绝；需配置真实模型通道」 | 引导文案偏离平台定位且暴露内部开发约束 | 按 §8.2/§8.4/§8.5 改为底座能力引导、阶段提示与面向用户的授权说明 |
| 11 | `echannel-agent-app/src/main/resources/static/index.html:292,296,298,403` | 与 Vue 对话页同源的排障示例、内部授权提示、`degradeReason` 原样展示 | 同上（静态演示页也是用户可见界面） | 同步按 §8 改造 |
| 12 | `echannel-agent-core/src/main/java/com/nxch/agent/core/tool/impl/SummarizeLogTool.java:40`（原工作区改动已恢复） | 曾出现工具描述被改为「对需求信息摘要：XXX」的占位改动 | 疑似误改/占位文本；与工具实际能力（日志摘要）和平台定位不符 | 已恢复为日志摘要描述（当前代码为原描述）；后续提交前保持校验（Q-08 已关闭） |
| 13 | `.ai-collab/README.md:4,50-54`；`openspec/changes/*` | 工程协作/门禁/档位/变更流程描述（本身是工程资产） | 属研发过程资料，不是产品能力 | 不纳入产品需求文档与验收；在产品文档中仅保留索引说明 |
| 14 | `docs/rdmp-deliverables/13.对话式需求管理接口抽取.md`、`14.UAT测试执行报告.md` 等历史交付物 | 含「真模型通道 6 工具」「工具清单 5 项」「旧确定性路由基线」等已变化口径 | 历史基线/过程文档；当前为 4 个对话工具、6 个注册工具（2 只读演示 + 4 对话） | 作为历史证据保留并在引用时注明基线时间；以当前规格 §10 为准 |
| 15 | `spec.md` 原 V1.0（已修订） | §6.5 FR-CO、AI 协作治理/门禁/任务卡/OpenSpec 等 | 与平台定位不符 | 已在 V2.0 中删除（见 A.1） |

---

**文档结束**

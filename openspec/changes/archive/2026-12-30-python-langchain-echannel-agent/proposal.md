# Proposal

## Why

现有 echannel-agent 是一套 Java/Spring 多模块（Maven）实现的 LLM 智能体系统，功能完整但技术栈固定、生态封闭。团队希望在同一仓库内提供一条 Python/LangChain 技术路线，用于快速原型迭代、接入 LangChain/LangGraph 生态（工具、checkpointer、interrupt 等），以及让 Python 系同事直接参与开发与联调。

目标：Python 版与既有 Java 版在协议面与行为面上完全对齐，可作为并行实现、黑盒验收（复用现有 agent-eval Python 评测套件）与后续演进的基线。

**对齐口径**：冲突时以 `openspec/specs/` 下 19 个既有 capability 主规范为准（新 capability 是摘要，不是替代）；Python 侧无法逐字复刻的实现差异（如原生 `tool_calls`）显式记录在 `design.md` 的「Python 侧偏差」一节。验收套件 `scripts/agent-eval/` 与建库脚本 `scripts/mysql/01..04` 保持只读复用，不改动。

## What Changes

- 在仓库内新增 Python 工程（与现有 Java 多模块并存，不改动 Java 代码）：Python 3.12 + FastAPI + LangChain 1.x（`langchain-core` / `langchain-openai` / `langchain-anthropic`）+ LangGraph 1.x（`StateGraph`、`interrupt_before`、`SqliteSaver`）+ SQLAlchemy 2.0 / PyMySQL + httpx + redis，构建一个功能等价的**单进程双端口**服务：9080 网关入口（限流、CORS、StripPrefix=2）与 9081 内部直连（不限流），对应 Java 侧 gateway/app/runtime/rdmp/graph 五个服务的合并。
- 对齐以下行为域（清单来自 Java 版与 19 个既有主规范）：
  - **对话运行时**：多轮 ReAct（最大迭代数钳制 `[1,16]`、默认 8）、阶段事件 `UNDERSTAND/PLAN/ACT/OBSERVE/ANSWER`（≤5 条、≤20 字、不泄漏 CoT）、系统 prompt 人设与禁用词过滤、`thinking`/`result`/`error` SSE 帧 + 15 秒心跳、同步/流式语义一致、响应字段契约（`status` 四值含缺省 `COMPLETED`、`steps`、`clarification{fields,prompt}`、旧字段 `text/evidence/confidence/actions/usage/degraded/degradeReason` 兼容）、输入校验（>20000 字符或空输入返回 HTTP 400）、幂等重试以 `(userId, sessionId, taskId)` 为键（仅非降级结果可缓存，同键并发互斥）、已收帧后断流不自动重放。
  - **模型抽象**：单一 guarded gateway，5 种可切换后端（provider 名沿用 Java：`mock` / `dashscope` / `ollama` / `agnes` / `newland`）、按 channel 的 connect/read 超时、`max-tokens` 截断翻倍重试一次（仅 newland strict 通道，部署配置 4096→16384、90 秒预算、首次超预算不重试）与「回答被截断」降级、空内容上报不完整、用量累加、整轮超时默认 180 秒（收敛 30–600）；工具调用采用 LangChain **原生 `tool_calls`**（与既有「模型输出单对象 JSON」的差异见 design 偏差清单）；mock 后端回显脱敏后的请求摘要（对齐 Java `MockRawModelGateway`）。
  - **安全守护链**：数据分级（L1=PII→脱敏，L2=secret→整轮阻断）、字段级脱敏（手机号/身份证/银行卡/JWT/AK/内网 IP/邮箱/私钥/Bearer）、payload 32KB（UTF-8 字节）上限、审计日志（仅 hash + 元数据）、守门拒绝分类文案（超限与密钥类区分、不暴露内部类别）、落盘日志脱敏。
  - **会话历史**：会话/槽位（SessionStore）默认内存（120 分钟 TTL、保留最近 20 轮）且 Redis 可选；对话历史（ConversationHistoryStore）默认 Redis、保留 7 天 / 50 会话 / 50 轮 / 每用户、摘要 60 字，四类 REST（list limit≤50、detail、PATCH 重命名 1–50、DELETE 幂等），按 `X-User-Id` 隔离（跨用户 404），持久化前脱敏（L1 掩码、L2 不落盘），存储不可用降级 `available=false` 且写入失败不影响响应。
  - **槽位与意图**：`DialogueSlots`（按工具分域、四种来源：用户原话/上游工具结果/解析所得的实体/模型推断；模型自造自由文本与分页/版本号不落槽）、`DialogueIntent`、复合键 `(userId, sessionId)` 隔离（memory/redis 一致）、降级轮 `PendingTurn` 恢复（"继续/重试"原样重放；`mayHaveWritten=true` 只读复核）、需求代码实体解析（`REQ-YYYYMMDD-NNNN` 或纯数字，歧义→候选列表+格式示例，1005 需用户确认不自动重试）、重复追问抑制（第二次起换表达方式）。
  - **对话工具**：目录含 `rdmp_requirement_create`/`query`/`query_by_code`/`approve`/`reject`，加演示工具 `read_config_snapshot`/`summarize_log`；写工具默认拒绝（仅当 `allowedTools` 显式包含才执行，未授权返回可读「需要授权」不抛异常）、`rdmp_requirement_query_by_code` 只读且不进写授权清单、严格参数绑定（未知字段/类型拒绝→`ToolCallInvalid / 参数`）、写前只读幂等查重与同 `X-Task-Id` 并发互斥、驳回意见必填追问、空结果诊断、新建默认审批人=当前操作人、工具调用经 guarded gateway 且审计含 `model.chat`。
  - **需求查询结果解构**：仅在成功且非空的只读需求查询轮触发二次模型调用（经 guarded gateway、零写入）；模型 JSON→Markdown 结构化拆解 + 结论先行的中文解读；`reqCode`/`title` 与查询结果一一对应，丢弃编造条目，单次最多解构条数可配（默认 10）且截断查询不解构；失败时保留原始结论与追踪号；用量累加、阶段摘要 ≤20 字；参数（开关/条数/超时/输出上限）可配置。
  - **RDMP 需求平台**：8 动作表驱动生命周期状态机（`submit_review`/`approve`/`reject`/`rework`/`start_dev`/`accept`/`close`/`cancel`，终态 `{CLOSED, CANCELLED}`，评审人 1008、终态 1002、`accept` 写 `acceptDate`、终态禁编辑 1007）、需求 CRUD（`title` 缺失 1006、`type`/`priority` 字典校验、页大小 ≤100 默认 20 按 id 倒序、`reqCode` 精确过滤、字典翻译、乐观锁 1005 不自动重试、编辑仅校验变更字典项）、每日 req-code 生成器（`REQ-YYYYMMDD-NNNN`，`UPDATE t_req_code_seq SET seq=LAST_INSERT_ID(seq+1)` + `INSERT IGNORE` 补行，Asia/Shanghai）、评论追加式（删除 405）、历史 `CREATE/UPDATE/TRANSITION/COMMENT`、统计 8 状态含 0、字典管理（内置 3 类 `REQ_TYPE`/`REQ_PRIORITY`/`REQ_STATUS_LABEL`、码唯一 1010、单类上限 200、使用保护 1009 引用扫描、不含 `PROJECT_STATUS`）、错误码 1001–1010 与 HTTP 映射（1001→404、业务码→400、未预期→HTTP 500 + `code=500` 固定文案）、`ApiResponse{code,message,data,traceId}` 信封。
  - **审批工作流（LangGraph 1.x `StateGraph`）**：NEW/EXISTING 双链（`submit→analyze/review_precheck→approval_opinion→[interrupt_before]→persist/review_persist`）、NEW 缺 `reviewer` 拒绝提交不创建实例、`interrupt_before(persist, review_persist)` 编排 HITL（`APPROVE/MODIFY/REJECT`，REJECT 意见必填，`X-User-Id` 校验不匹配零写入）、SQLite checkpointer 默认（重启恢复、幂等再提交复用原实例）、委托只读分析（任务 id `a2a-analyze-<workflowId>`、GetTask-before-send 复用、轮询至终态、失败分类 timeout/unreachable/unavailable/auth-required 各自可读消息、`delegate-enabled=false` 回退本地只读工具）、NEW persist 后按 `submit-after-persist`（`submit-review` 默认 / `none`）、EXISTING persist 经 TRANSITION、workflow viewer（mermaid/plantuml 自实现、轨迹含节点/next/状态快照、按时间正序、不存在实例返回空轨迹、永不推进）。
  - **A2A 1.0 JSON-RPC**（不引 SDK）：AgentCard `/.well-known/agent-card.json` 按前缀区分 runtime/graph 两份（裸路径合并一份按参数路由）；`SendMessage`/`GetTask`；runtime 委托异步返回 `working` 并轮询终态，同 taskId 非 failed 复用；task 终态落盘 `./data/a2a-tasks/<taskId>.json`；错误码 `-32001`（版本）/`-32002`（缺身份/授权）/`-32602`（参数）；graph `submit`/`decide`（APPROVE/MODIFY 需 `X-Allowed-Tools` 含 `rdmp_requirement_persist`）；`X-User-Id`/`X-Trace-Id`/`X-Allowed-Tools` 透传再校验（两侧默认拒绝写）。
  - **AG-UI 事件流**：`POST /agui` SSE 帧（`RUN_STARTED`/`RUN_FINISHED`、`REASONING_MESSAGE_*` + `CUSTOM phase`、`TOOL_CALL_START/END`、`TEXT_MESSAGE_START/CONTENT/END`、`RUN_ERROR`），`outcome{status,traceId,interrupts[],resume[]}`，写操作确认走 `interrupts[]` + 同 `threadId` `resume[]`（语义复刻 Java），用户可见帧只含中文摘要。
  - **网关与限流**：单进程双端口（9080 网关 / 9081 直连）；前缀路由 `/api/rdmp`、`/api/agent`、`/api/graph`、`/api/runtime`（`StripPrefix=2`）；CORS 不回 `*`；自实现非阻塞令牌桶（容量 10、5/s、`/api/agent|/api/graph|/api/runtime` 三前缀共享一桶，`/api/rdmp` 与 `/actuator/health` 豁免、OPTIONS 不消耗），429 返回 `{code:4290,message:"请求过于频繁，请稍后再试",traceId}`（无 `data` 字段），限流日志每秒上限 20（`0` 不限）+ `.summary` 汇总行；`X-Trace-Id` 缺失生成（网关 32 位十六进制）/透传/回写，`X-User-Id` 只透传缺省 `anonymous`。
  - **可观测性**：`/actuator/health`（`{"status":"UP"}`，依赖异常降级）与 `/health`（依赖明细，db down 时 503 + `status=down`）；`GET /api/v1/admin/health/summary` 返回 `env`/`modelProvider`/`sessionStore`/`toolCount`/`guardDefaultClass`（camelCase，不含密钥）；`GET /api/v1/admin/tools`（name/permission/timeoutSeconds/maxResultBytes/description）；`service.started` 启动横幅（name/port/profiles/costMs，开关 `agent.startup.report.enabled`）；日志事件名与字段对齐主规范（`gateway.route`、`gateway.route.miss`、`gateway.rate-limit.rejected(.summary)` 等）、级别口径与落盘脱敏、日志旁路（不改变业务结果）。
  - **测试/评测**：复用 `scripts/agent-eval/` 套件（不改文件），以 5 个 CLI 参数分别指向 Python 单进程双端口（`--base/--rdmp/--graph/--runtime` → 9081 前缀，`--gateway` → 9080）；`--requires api,mock` 55 条作为 CI 门槛（`FAIL=0 && ERROR=0`，12 条 `expect_defect` 允许 `DEFECT-REPRO`/`DEFECT-FIXED`）；`--requires real` 66 条作为 nightly/人工（真实模型或自建返回 `tool_calls` 的 OpenAI-compatible 桩）；移植 `smoke-rdmp` 26 断言与守护链/状态机/工作流单测为 pytest。
- 非功能目标（明确不做）：鉴权认证层、审计落库、可逆脱敏映射、审批通知、RAG/向量库、多 agent 任务包（契约保留 404）、Spring Cloud 配置中心、`local_model_stub.py` 兼容（决策为原生 `tool_calls`，该桩不作验收路径）、`dev-standards` 的 Python 编码规约映射（独立条目/后续 change）。

## Capabilities

### New Capabilities

- `pyagent-dialogue-runtime`: Python 对话运行时行为域——多轮 ReAct 与记忆上下文、阶段事件、同步/流式对话契约（响应字段与 SSE 帧）、幂等与并发、guarded model gateway（5 后端、原生 tool_calls、截断重试、空内容与超时）、安全守护链与日志脱敏、人设与对话文案、需求查询结果解构。
- `pyagent-session-and-slots`: 会话与对话历史存储（SessionStore 内存默认/Redis 可选；对话历史 Redis 默认；保留策略；持久化前脱敏；REST 管理与隔离）、槽位/意图/字段来源、实体解析、降级轮恢复与续问。
- `pyagent-rdmp-domain`: RDMP 需求领域——8 动作状态机、CRUD/评论/历史/统计/字典、req-code 生成器（LAST_INSERT_ID）、乐观锁、`ApiResponse` 信封与错误码 1001–1010（HTTP 映射）、对话工具目录与写工具默认拒绝授权、参数绑定、幂等查重、执行三段编排。
- `pyagent-approval-workflow`: LangGraph 1.x 审批工作流——NEW/EXISTING 双链、`interrupt_before` HITL、SQLite checkpoint 重启安全、委托只读分析（A2A 任务协议与失败分类）、persist 后行为、workflow viewer（mermaid/plantuml + 轨迹，只读）。
- `pyagent-interop-and-gateway`: A2A 1.0 JSON-RPC（AgentCard/SendMessage/GetTask/落盘/透传再校验）、AG-UI SSE 帧与写确认、单进程双端口入口与 StripPrefix 路由、fail-fast 令牌桶限流（429 信封/日志闸门）、trace 与用户标识传播、可观测性端点与日志事件。

### Modified Capabilities

（无——本 change 只新增 Python 实现与 5 个新 capability；`openspec/specs/` 下 19 个既有 capability 的需求文本保持不变。当新 capability 与既有主规范冲突时，以既有主规范为准。）

## Impact

- **新增**：`pyagent/` Python 包（对话运行时、工具层、RDMP 领域、LangGraph 工作流、A2A/AG-UI 协议、网关/限流、可观测性）、`pyagent/` 下 `requirements.txt`/`pyproject.toml`、`tests/`、`scripts/run-pyagent.sh` 与 `scripts/run-pyagent.ps1`、`Dockerfile.py`（Python 3.12-slim + uvicorn，`EXPOSE 9080 9081`）、`.env.example`。
- **复用（只读）**：`scripts/mysql/01..04`（schema 与字典种子，Python 侧读写同一套表，不新建表、不校验 reviewer 注册）、`scripts/agent-eval/`（eval.py / cases.json 等，不改动）。
- **依赖**：Python 3.12（开发机 3.9 需另装 3.12 或用容器）、FastAPI、uvicorn、`langchain-core>=1,<2`、`langchain-openai`、`langchain-anthropic`、`langgraph>=1.3,<2`、`langgraph-checkpoint-sqlite`、`sqlalchemy>=2.0`、PyMySQL、httpx、redis、pytest。
- **不影响**：`echannel-agent-*` 全部 Java 模块、`pom.xml`、既有 `openspec/specs/` 全部 19 个 capability 的需求文本。
- **验收基线**：pytest 单测 + `scripts/agent-eval/` 套件 `--requires api,mock` 55 条 `FAIL=0 && ERROR=0`（CI 门槛）；`--requires real` 66 条 nightly/人工；Java 与 Python 并行 A/B 对照（端口 8080–8085 vs 9080/9081，共享 MySQL，Redis 用独立键空间/库）。

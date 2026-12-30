# Design

## Context

现有 Java 实现横跨 8 个 Maven 模块（gateway/app/runtime/rdmp/graph/common/core/web），5 个独立进程（gateway 8080、app 8081、runtime 8082、rdmp 8084、graph 8085），无 Nacos（路由与网关用 Spring Cloud Gateway MVC；服务间用 HTTP + A2A JSON-RPC）。Python 版以单仓库内并存的 `pyagent/` 包提供功能等价能力。技术约束与事实基线：

- 不改动 `echannel-agent-*` 任何 Java 代码，二者在同一仓库并存但互不依赖。
- 数据库与 Java 版共用同一套 MySQL schema（`scripts/mysql/01..04`），Python 侧只做读写，不做 schema 变更。7 张表：`t_req_project`、`t_req_requirement`、`t_req_comment`、`t_req_history`、`t_req_code_seq`、`t_sys_dict_type`、`t_sys_dict_item`；种子含 3 类字典（`REQ_TYPE`/`REQ_PRIORITY`/`REQ_STATUS_LABEL`），**无用户表**。
- 网关全部前缀 `StripPrefix=2`：`/api/agent/**`→app、`/api/rdmp/**`→rdmp、`/api/graph/**`→graph、`/api/runtime/**`→runtime；服务内部路径是剥离后的 `/api/v1/**`、`/actuator/health`、`/a2a`、`/agui`、`/.well-known/agent-card.json`。A2A/AG-UI 挂在 runtime/graph 根路径，网关路由表未覆盖。
- 对齐口径：冲突时以 `openspec/specs/` 下 19 个既有主规范为准；新 capability 的 spec 已按此补齐缺口与矛盾。
- 验收基线复用 `scripts/agent-eval/` 套件（eval.py + cases.json，不改文件）。套件只支持 CLI 参数（`--base/--rdmp/--graph/--runtime/--gateway`），**没有任何 `EVAL_TARGET_BASE_URL` 环境变量**；`agent_openai_shim.py` 是外部 OpenAI 客户端到 `/api/v1/chat` 的门面而非模型后端；模型桩 `local_model_stub.py` 是 Anthropic Messages 协议返回文本单对象 JSON。
- Java 审批工作流不是自研状态机，而是 Spring AI Alibaba Graph（`StateGraph` 同形 API）：默认 file checkpoint，HITL 用 `interruptBefore(persist, review_persist)` + `updateState` + `withResume`，以快照 `next` 判断挂起。

## Goals / Non-Goals

**Goals：**
- 单进程 Python 服务，双端口：**9080 网关入口**（限流、CORS、StripPrefix=2 路由）+ **9081 内部直连**（带前缀语义但不限流，供 eval 直连与本地调试）。内部按 Python 包划分域：对话运行时、RDMP 领域、LangGraph 工作流、A2A/AG-UI 协议、网关限流、可观测性。
- LangGraph 1.x `StateGraph` 承载审批工作流，`SqliteSaver`（默认，跨重启）或 Postgres（可选）作为 checkpointer，`interrupt_before` 实现 HITL，行为同构 Java。
- 模型调用统一走 guarded gateway，5 后端（`mock`/`dashscope`/`ollama`/`agnes`/`newland`）与 Java 一一对应；工具调用使用 LangChain 原生 `tool_calls`（见「Python 侧偏差」）。
- 与 Java 版共享同一 MySQL 库、同一协议面（REST/SSE/A2A/AG-UI/actuator 形状），可并行运行做 A/B 对照与黑盒验收。

**Non-Goals：**
- 鉴权认证层（Java 版也不做，靠网关上游）。
- 审计落库、可逆脱敏映射、审批通知、RAG/向量库、多 agent 任务包（契约保留 404）。
- Nacos/配置中心（改用 `.env` + 环境变量）。
- 多进程拆分（Java 版的 5 进程拓扑收敛为 1 进程双端口）。
- `local_model_stub.py` 兼容（原生 `tool_calls` 后该桩不作验收路径）。
- `dev-standards` 的 Python 编码规约映射（留待独立 change）。

## Decisions

### D1: 单进程双端口拓扑与路由
**Decision**：单一 FastAPI 进程内运行两个 uvicorn Server（共享 asyncio 循环与进程内状态）：
- `:9080` 网关：匹配 `/api/{agent,rdmp,graph,runtime}/{rest}`（StripPrefix=2 语义）后转发/重写到同一进程内的逻辑路由；`/api/agent|graph|runtime` 三前缀进入令牌桶限流；CORS 在此处理；未匹配的 `/api/**` 返回 404 并记 `gateway.route.miss`；`/actuator/health` 直通不限流。
- `:9081` 内部直连：接受带前缀路径（`/api/{agent,rdmp,graph,runtime}/...`，用于 eval `--base/--rdmp/...`）与裸路径（`/api/v1/**`、`/actuator/health`、`/a2a`、`/agui`、`/.well-known/agent-card.json`），**不经过令牌桶与 CORS**。
- 逻辑服务内的路径与 Java 完全一致：`/api/v1/chat`、`/api/v1/chat/stream`、`/api/v1/conversations...`、`/api/v1/admin/health/summary`、`/api/v1/admin/tools`、`/api/v1/requirements...`、`/api/v1/workflows/...`；`/api/graph/**`→工作流，`/api/rdmp/**`→RDMP，`/api/agent/**`→对话/管理，`/api/runtime/**`→runtime（对话 + A2A + AG-UI）。
- 端口 **9080/9081**（避开 Java 8080–8085；原 tasks 的 8082 与 Java runtime 冲突故弃用）；`Dockerfile.py` `EXPOSE 9080 9081`。
- A2A/AgentCard 按前缀区分：`/api/graph/a2a`（graph）与 `/api/runtime/a2a`（runtime）各自返回自己的 AgentCard；裸路径 `/a2a` 与 `/.well-known/agent-card.json` 合并为一份（skills 取并集，按请求参数路由：`analysisMode=requirement_analysis`→runtime 分析；`workflowId`/`action`→graph 工作流）。

**Rationale**：Java 的评测拓扑里 eval 直连各服务不限流、经网关限流；单端口合并后无法区分 `--base` 直连与 `--gateway` 请求（路径相同），双端口复刻了二者语义，eval 套件无需改动。9080/9081 避开 Java 端口才能并行 A/B。

**Alternatives considered**：
- 单端口全限流：普通 eval 用例会随机 429，I-15 又要求限流存在，不可兼得。
- 保持 Java 五端口：与「单进程」目标冲突，部署/联调成本高。

### D2: LangGraph 1.x 承载审批工作流
**Decision**：用 `langgraph.graph.StateGraph` 定义 NEW 链（`submit→analyze→approval_opinion→[interrupt_before persist]→persist`）与 EXISTING 链（`submit(mode=existing)→review_precheck→approval_opinion→[interrupt_before review_persist]→review_persist`），条件路由 `NEEDS_INPUT`/`FAILED`/END；`interrupt_before(persist, review_persist)` + `update_state`（写 `decision`/`decidedOpinion`/`traceId`）+ `resume`；挂起判定用快照 `next` 是否指向待执行节点（与 Java 同构）；`thread_id = workflowId`（缺省 `wf-<uuid>`）。状态键名与值对齐 Java `RequirementWorkflowState`（`workflowId/title/description/priority/missingFields/analysis/analysisSummary/delegatedTaskId/userId/reviewer/approvalOpinion/decision/decidedOpinion/requirementId/targetRequirementId/targetReqCode/reviewMode/targetStatus/targetVersion/expectedVersion/traceId/status/failure`）。节点行为按状态键做 replace 语义（不追加）。

**Checkpointer**：默认 `SqliteSaver`（`langgraph-checkpoint-sqlite`，如 `/data/graph-checkpoints.sqlite`），Postgres 可选，`MemorySaver` 仅单测；依赖 `langgraph>=1.3,<2`、`langgraph-checkpoint-sqlite`。

**Viewer**：`get_state_history` 提供轨迹（节点、next、状态快照）；mermaid 可复用绘制逻辑，**PlantUML 需自实现导出**（LangGraph 无内置）；轨迹按时间正序展示；**不存在的实例返回空轨迹而非错误**（与主规范及 Java `GraphViewQuery` 一致；业务码 1011/1012 仅用于结构图生成/轨迹读取异常，HTTP 200 信封）；查看器永不调用 `invoke/update_state/resume`。

**Rationale**：LangGraph 1.x 的 checkpoint + interrupt 与 Java 的「每节点 checkpoint + 重启恢复 + 幂等再提交 + 编译期中断点」一一对应；`interrupt_before` 与 Java 同构，避免 `interrupt()` 在节点内语义差异带来的行为偏移。LangGraph 1.x 是当前维护线（PyPI 最新 1.3.6，要求 Python>=3.11），0.1.x 会把 `langchain-core` 拖回 `<0.3` 的 2024 年旧栈且缺 modern checkpoint 包兼容。

**Alternatives considered**：
- 锁 `langgraph>=0.1,<0.2`：依赖链陈旧、与 langchain 1.x 不兼容、checkpoint-sqlite 也需锁旧版，弃用。
- 用 `interrupt()` + `Command(resume=...)`：更现代但与 Java 快照 `next` 语义不同，弃用。
- 自研状态机：可控但要重造重启恢复/历史/中断，且背离引入 LangGraph 生态的目标，弃用。

### D3: 模型 gateway 与工具调用协议
**Decision**：provider 名沿用 Java：`mock` / `dashscope` / `ollama` / `agnes` / `newland`（`MODEL_PROVIDER` 环境变量切换，默认 `mock`）。`dashscope` 走 OpenAI 兼容 `POST /chat/completions`（`langchain-openai.ChatOpenAI`）；`agnes` 走 Anthropic Messages（`ChatAnthropic`，`x-api-key`）；`newland` 走 Anthropic Messages `/v1/messages`（`ChatAnthropic`，`Authorization: Bearer`）；`ollama` 走原生 `POST /api/chat`；`mock` 回显 `[MOCK] ... 请求摘要：<脱敏后前 80 字>`（对齐 Java `MockRawModelGateway`）。所有后端统一经 guarded gateway（出网检查/脱敏/审计/32KB）。

**工具调用**：LangChain 原生 `tool_calls`（`.bind_tools()`），不用「模型输出单对象 JSON」协议。

**超时与截断**：每个 provider 可配 connect/read 超时（非零缺省）；`newland` strict 通道：`finish_reason=length` 且触达上限时以 `retry-max-tokens` 翻倍重试一次（部署默认 4096→16384，可配），总重试预算 90 秒，首次已超预算不重试；两次均截断上报「回答被截断」；正常结束但空内容上报「输出为空」；重试用量累加；诊断日志记 stop reason/块类型/用量/traceId，用户文本不含内部术语。整轮对话超时默认 180 秒，收敛到 `[30,600]`。`max-payload-bytes` 32KB（UTF-8 字节，脱敏后判断）。

**Rationale**：复用 LangChain 1.x 成熟 client 与 tool binding；保留 Java provider 名与配置键语义便于 A/B。

**Alternatives considered**：
- 单对象 JSON 协议（对齐 Java/eval stub）：能兼容 `local_model_stub.py`，但放弃 LangChain 原生工具能力，且用户明确选择原生 `tool_calls`（记偏差）。
- LiteLLM：额外抽象层，与 LangChain 工具调用生态不直接，弃用。

### D4: 数据层与两套会话存储
**Decision**：SQLAlchemy 2.0（同步 Engine 在 threadpool 或异步）映射 7 张表，不新建表。
- **req-code**：`UPDATE t_req_code_seq SET seq=LAST_INSERT_ID(seq+1) WHERE stat_date=:` + 若 0 行则 `INSERT IGNORE` 再执行；同连接 `SELECT LAST_INSERT_ID()` 取号；日期 `Asia/Shanghai`；格式 `REQ-yyyyMMdd-%04d`；`uk_req_code` 冲突外层最多重试 3 次（对齐 Java；**不使用 `UPDATE ... RETURNING`**，MySQL 不支持）。
- **乐观锁**：`WHERE version=?` 或 SQLAlchemy `version_id_col`；0 行更新→1005 不自动重试。
- **usages 保护**：字典项停用/删除前扫描 `t_req_requirement` 的 `type/priority/status` 与 `t_req_history` 的 `field+old_value/new_value` 引用（1009），不依赖 `version` 列。
- **会话/槽位 SessionStore**：默认内存（TTL 120 分钟、保留最近 20 轮），Redis（`redis.asyncio`）可选；复合键 `(userId, sessionId)` 隔离。
- **对话历史 ConversationHistoryStore**：默认 **Redis**（对齐 Java 现状），键格式与 Java 兼容（`nxch:agent:conv:idx:{userId}` ZSET、`meta:{userId}` HASH、`turn:{userId}:{sessionId}` LIST）；可选 key 前缀/库号配置用于并行 A/B；Redis 不可用时列表 `available=false` 空页、写入失败静默告警不改响应；单轮 >32KB 裁剪 evidence 明细；持久化前脱敏（L1 掩码、L2 不落盘、标题先脱敏）；保留 7 天/50 会话/50 轮/60 字摘要/默认标题 30 码点（空则「新会话」）/重命名 1–50 码点/分页默认 20 最大 50、`before` 游标为 updatedAt 毫秒。

**Rationale**：同库同表可并行 A/B；`LAST_INSERT_ID` 在同库并发下与 Java 安全兼容；对话历史默认 Redis 与 Java 行为一致（支持 A/B 与 eval 的 E 维度）。

**Alternatives considered**：
- Python 历史默认内存：设计原方案，但与 Java 行为不符、A/B 不共享；已按决策改为 Redis 默认。

### D5: 网关限流与 trace
**Decision**：自实现**非阻塞（fail-fast）令牌桶**（不引 `aiolimiter`，其 `AsyncLimiter.acquire()` 是等待型语义）：容量 10、补充 5/s，`/api/agent`、`/api/graph`、`/api/runtime` 三前缀共享同一桶（SHALL NOT 按前缀分别计数），`/api/rdmp` 与 `/actuator/health` 豁免，OPTIONS 不消耗令牌；阈值可配置并重启生效。429 响应体为 `{"code":4290,"message":"请求过于频繁，请稍后再试","traceId":...}`（**无 `data` 字段**）；限流拒绝逐次日志 `gateway.rate-limit.rejected`（rule/key/clientIp/method/path/status/code），同秒上限 `log-max-per-second` 默认 20（`0` 不限），超限仅计数并在秒末补 `gateway.rate-limit.rejected.summary suppressed=N count=M`；被拒请求不产生 `gateway.route`。路由日志 `gateway.route`（route/upstream/method/path/status/costMs），2xx/3xx INFO、4xx WARN、5xx ERROR；未匹配 `/api/**` 404 记 `gateway.route.miss`；OPTIONS/运维接口/非 `/api/**` 不记路由日志。Trace：入口无 `X-Trace-Id` 时生成（网关 32 位无横线 UUID）、写响应头、经 `contextvars` 传播、finally 清理；各逻辑服务缺省生成带横线 UUID；`X-User-Id` 只透传不生成，缺省 `anonymous`；出站调用携带同一 `X-Trace-Id`，无入站时用 `-` 占位。CORS：不接受 `*`（按 Origin 回显，`allow_credentials=true`，暴露 `X-Trace-Id`）。

**Rationale**：严格复刻 Java 令牌桶与信封语义；`contextvars` 适配 async。

### D6: A2A 1.0 不引 SDK、AG-UI 语义
**Decision**：A2A 用 FastAPI + Pydantic 手写 JSON-RPC 2.0：`POST /a2a` 的 `SendMessage`/`GetTask`；AgentCard 按 D1 区分；runtime 委托异步（SendMessage 立即返回 `state=working`，后台执行，同 taskId 非 failed 复用，终态落盘 `./data/a2a-tasks/<taskId>.json`，文件名取 `taskId` 安全化 + `.json`，内容 `TaskSnapshot{id,contextId,state,text,metadata}`）；graph A2A 不落盘、读 checkpoint。错误码：`-32700/-32600/-32601/-32602/-32603` + `-32001`（协议版本不支持）+ `-32002`（缺身份/授权）；GET/POST 均 200 承载 JSON-RPC 错误。`SendMessage` 参数：`params.message`/`taskId`/`analysisMode`；graph 的 `action=decide` 中 APPROVE/MODIFY 要求 `X-Allowed-Tools` 含 `rdmp_requirement_persist`，REJECT 不需。委托失败分类 `TIMEOUT`→`需求分析超时，任务已保留，可重试取回`、`UNREACHABLE`→`需求分析服务暂不可达（状态码 X）`、`UNAVAILABLE`→`需求分析服务暂不可用`，不得把超时表述为不可达。

AG-UI：`POST /agui` SSE（超时 210s），SSE `event` 名 = 帧 `type`，`data` = `AguiEvent{type,threadId,runId,messageId,delta,name,value,outcome}`；thinking 每事件 4 帧（`REASONING_MESSAGE_START/CONTENT/END` + `CUSTOM name=phase value={phase,seq}`）；每轮固定 `TOOL_CALL_START`/`TOOL_CALL_END`、`TEXT_MESSAGE_START/CONTENT/END`、`RUN_FINISHED`；`RUN_FINISHED.outcome={status: completed|interrupted|failed, traceId, interrupts[], resume[]}`；`interrupts[]` 元素 `{interruptId: threadId+"-write-confirm", phase:"confirm_write", prompt, options:["APPROVE","REJECT"]}`；触发条件为降级原因含「授权」或 `NEEDS_CLARIFICATION && clarification.prompt 含「授权」`；`resume` 语义复刻 Java：`decision=="REJECT"` → 「已取消本次操作，未写入任何数据」（degradeReason `用户驳回`），否则以授权写工具 `[rdmp_requirement_create, rdmp_requirement_approve]` 重跑原 message；异常发 `RUN_ERROR`（delta=`问答服务暂不可用，请稍后重试`，outcome={traceId}）；按 `threadId` 隔离，并行会话不串。

**Rationale**：与 Java 协议面逐字段对齐，黑盒 eval 的 I-07..I-13、J-02 才可跑通。

### D7: 验收编排与基线
**Decision**：
- 套件文件只读复用：`eval.py` 用 CLI 参数指向 Python 双端口：
  `--base http://127.0.0.1:9081/api/agent --rdmp http://127.0.0.1:9081/api/rdmp --graph http://127.0.0.1:9081/api/graph --runtime http://127.0.0.1:9081/api/runtime --gateway http://127.0.0.1:9080`。
- **CI 门槛** = `pytest tests/` + `eval.py --requires api,mock`（33+22=55 条），`FAIL=0 && ERROR=0`；12 条 `expect_defect` 允许 `DEFECT-REPRO`/`DEFECT-FIXED`；6 条 `manual` 另写 Python 版人工评审要点（A-13 及 Java 专有检查项）。
- **real 66 条**为 nightly/人工：用真实模型 key（newland/dashscope）或新增返回 `tool_calls` 的 OpenAI-compatible 桩（放 tests 支撑目录，不改 `scripts/agent-eval/` 现有文件）；`local_model_stub.py` 不作验收路径。
- mock 22 条在 `MODEL_PROVIDER=mock` 的实例上跑；real 66 条在真实 provider 实例上跑；两段顺序执行（共享 MySQL 写库，避免 fixture 互扰）。`api` 33 条任意 provider 均可。
- `agent_openai_shim.py`、`rdmp_proxy.py` 仅用于外部语义套件（需 registry.json 与 rdmp-ops.log），不是本 change 的验收主路径；Python 工具必须经 HTTP 调 RDMP 上游（配置为可指向 rdmp_proxy）。
- 运行脚本 `scripts/run-pyagent.sh`（附 `run-pyagent.ps1`）：检查 Python 3.12 → 探测 MySQL/Redis → `01→04` 建库（`--reset-db` 重建）→ 启动双端口 → 等待 `/actuator/health` 为 `UP` → 跑 eval api,mock → 输出 `reports/pyagent-eval-api-mock.md`；`--mode real` 切真实 provider 重跑 real。
- A/B 对照：Java（8080–8085）与 Python（9080/9081）并存，共享 MySQL、顺序执行 eval（避免 fixture 互扰），Redis 用不同库/前缀；报告对比逐用例状态。

**Rationale**：套件无环境变量入口、`--base` 与 `--gateway` 必须分开（见 D1），mock/real 需要不同 provider；`api+mock` 是可离线确定性回归底线。

### D8: 需求查询结果解构
**Decision**：在成功的只读需求查询轮之后（结果非空、本轮无写操作尝试、开关开启、查询结果未被截断）触发一次独立的解构模型调用，经 guarded gateway（沿用本轮 traceId、审计、脱敏、32KB）。模型按约定 JSON 输出（`summary`、`items[{reqCode,title,objective,subtasks,acceptanceCriteria,risks,impactScope}]`、`crossCutting{themes,dependencies,suggestedNextSteps}`），运行时校验并按 `reqCode+title` 与查询结果一一对齐、丢弃结果集外条目、单次最多解构 `max-items`（默认 10）条并对超限说明“仅解构前若干条”；再由运行时渲染为 Markdown（结论先行的中文解读 + 表格/列表，不暴露原始 JSON）；失败（非 JSON/截断/空/被拦截/超时/不可用）保留原查询结论并附可读「解构未完成」提示与 traceId；用量为两次实际调用之和、阶段摘要 ≤20 字；解构参数（开关/条数/超时/输出上限）配置化，解构耗时不突破整轮超时预算；解构不改写工具白名单、授权清单、槽位、待办意图。

**Rationale**：对齐主规范 `requirement-result-decomposition` 全部 7 条需求，补齐原规划缺失。

### Python 侧偏差（对齐匹配口径下的显式差异）

1. **工具调用协议**：LangChain 原生 `tool_calls`（取代既有主规范 `rdmp-dialogue-tool-calling` 的「模型返回单对象 JSON」约定）；`local_model_stub.py`（文本 JSON）不兼容，改用真实模型或 tool_calls 桩。
2. **单进程双端口**：Java 五进程（8080/8081/8082/8084/8085）合并为 1 进程 9080/9081；裸 `/a2a` 与 `/.well-known/agent-card.json` 合并一份（skills 并集、按参数路由），带前缀路径仍按 runtime/graph 区分。
3. **查看器错误码**：不存在的实例返回空轨迹（与 Java `GraphViewQuery` 一致）；结构图生成失败/轨迹读取失败返回业务码 1011/1012（HTTP 200 信封）。
4. **provider 实现**：dashscope/agnes/newland 用 LangChain client 封装（请求头/路径语义对齐 Java），`ollama` 走原生 `/api/chat`（与 Java 一致，非 OpenAI 兼容）。
5. **会话历史**：默认 Redis（与 Java 一致）；SessionStore（槽位窗口）内存默认、Redis 可选。

## Risks / Trade-offs

- **[R1] LangGraph 1.x 版本锁定**：升级走独立 change；`langgraph-checkpoint-sqlite` 需与 `langgraph-checkpoint` 版本兼容，锁 `langgraph>=1.3,<2` 并固定 saver 版本；本机 Python 3.9.13 不满足，需另装 3.12/用容器（与 `Dockerfile.py` 一致）。
- **[R2] 同库并发写 `t_req_code_seq`**：MySQL 无 `UPDATE ... RETURNING`；严格复刻 Java 的 `LAST_INSERT_ID(seq+1)` + `INSERT IGNORE` + `Asia/Shanghai` + 外层 3 次无退避冲突重试；并测并发取号不重号。
- **[R3] SQLite checkpointer 并发**：单 worker 默认；多 worker 场景配置切 PostgresSaver（可选依赖）。
- **[R4] 19 个既有 spec 对齐面大**：已按主规范补齐缺口；验收看断言（api+mock 55 条）与 pytest；实现偏差记入上文，不修改主规范文本。
- **[R5] 脱敏守护链与文案重写**：脱敏正则逐条移植 Java 单测；守门拒绝区分超限 vs 密钥两类文案，且不出现内部类别；L1/L2 语义按 Java `DefaultDataClassifier`/`DefaultMasker`（L2 仅 5 条密钥/凭据模式，不含证件号；32KB 在脱敏后按 UTF-8 字节判断；`DefaultMasker` 与日志脱敏 `LogMasker` 是两套规则，均需实现）。
- **[R6] 原生 tool_calls 偏差**：既有主规范「模型 MUST 返回单对象 JSON」在 Python 侧不成立；若后续需要契约一致，应改主规范（独立 change）。同时 mock provider 需逐条对照 mock 22 条断言（F-06 依赖 `[MOCK]…请求摘要` 回显脱敏号）。
- **[R7] 单进程双端口**：两个 uvicorn Server 共享 loop/状态，需自写启动器（uvicorn `Server` + asyncio.gather）；`gateway.route`、限流只挂 9080；须确认 eval `--base`（9081）不受限流。
- **[R8] 需求结果解构与流式事件**：解构为查询轮后的第二次模型调用，需处理 SSE 阶段摘要/用量累加、超时预算、失败回退；与写操作轮互斥的判断需在编排层显式实现。

## Migration Plan

1. **Phase 1（骨架与网关）**：`pyagent/` 包、`pyproject.toml`（Python 3.12 依赖）、`.env.example` 与 `pyagent/config.py`；主入口双端口（9080 网关 + 9081 直连）+ StripPrefix 路由 + CORS + 统一异常（422→400 信封）；`/actuator/health` + `/health`；admin summary/tools；trace/`service.started`；fail-fast 令牌桶与 429。
2. **Phase 2（RDMP 领域）**：SQLAlchemy 映射 7 张表；LAST_INSERT_ID req-code；8 动作状态机；CRUD/评论/历史/统计/字典；错误码与 HTTP 映射；smoke-rdmp 26 断言移植。
3. **Phase 3（对话运行时）**：model gateway（5 后端 + 原生 tool_calls + 截断重试 + mock 回显）；guard（L1/L2 脱敏、32KB、文案、日志脱敏）；LGA 记忆/阶段事件/有界循环；人设/禁用词/文案；同步+SSE 契约与幂等；工具调用（6/7 工具、授权、幂等查重、空结果诊断、三段编排）；需求结果解构。
4. **Phase 4（会话与槽位）**：SessionStore 内存/Redis；ConversationHistoryStore Redis + 持久化前脱敏 + REST；槽位四来源/字段策略；实体解析；PendingTurn/续跑。
5. **Phase 5（审批工作流）**：LangGraph 1.x StateGraph 双链；SQLite checkpoint + interrupt_before；HITL 与身份校验；委托只读分析；persist 行为；viewer（mermaid/plantuml、轨迹、空轨迹）。
6. **Phase 6（互联）**：A2A（AgentCard/JSON-RPC/落盘/透传/失败分类）；AG-UI 帧与 interrupts/resume；对话工具注册与审计。
7. **Phase 7（验收）**：pytest 全套；run-pyagent.sh/.ps1；eval api+mock 55 条通关并输出报告；real nightly（真实模型或 tool_calls 桩）；README Python 章节；Dockerfile.py。
8. **回滚**：Python 版是纯增量，回滚即删 `pyagent/`、`tests/`、`scripts/run-pyagent*`、`Dockerfile.py`，不影响 Java 版与既有规范。

## Open Questions

- AG-UI 写确认 `resume` 复刻 Java 的「非 REJECT 直接放宽写工具并重跑原 message」语义（非 checkpoint 恢复）——已按主规范/Java 行为实现，如需真 checkpoint 统一另开 change。
- 是否新增返回 `tool_calls` 的本地模型桩（用于离线跑 real 66 条）——默认可选，不阻塞 api+mock 门槛。
- `dev-standards` 的 Python 编码规约映射——留待独立 change。

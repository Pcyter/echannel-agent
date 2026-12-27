# echannel-agent

电子渠道 Agent 能力底座（P0）。JDK 21 + Spring Boot 4.2.1，Maven 多模块 + Vue 3 前端。

需求与变更记录见 `openspec/`：`openspec/specs/` 是当前能力基线，`openspec/changes/` 是在途变更（提案 / 规格增量 / 设计 / 任务）。产品化说明与历史方案见 `docs/`。

## 模块结构

| 模块 | 职责 | 依赖 |
| --- | --- | --- |
| `echannel-agent-core` | 工具契约、运行时端口、数据分级/脱敏/守门、会话、审批 | 无业务依赖 |
| `echannel-agent-model` | 模型适配：Mock / DashScope / Ollama / agnes / newland（后两者为 Anthropic Messages 协议），统一走出网守门 | core |
| `echannel-agent-tools` | AgentTool 实现，全部只读起步 | core |
| `echannel-agent-app` | 启动模块：HTTP 接入、配置装配、A2A 调用适配（:8081）；`agent.runtime.mode=embedded\|a2a` 切换运行时归属 | core + model + tools + runtime |
| `echannel-agent-runtime` | 独立 AgentScope 问答服务（:8082）：多轮思考、工具执行、会话/历史存储、守门、A2A 1.0 与 AG-UI 事件流；可执行包为 `echannel-agent-runtime-exec.jar` | core + model + tools |
| `echannel-agent-graph` | 需求审批工作流服务（:8085）：四节点 `StateGraph`、HITL 中断恢复、文件检查点、A2A 1.0 服务端 | core + graph-core |
| `echannel-agent-rdmp` | 需求平台管理（RDMP）：需求/评论/历史/统计/字典与受控 MCP 工具面，自有 MySQL（:8084）；项目管理能力已下线（`t_req_project` 为历史遗留表） | 独立（编译不依赖 app/core） |
| `echannel-agent-gateway` | 后端网关：统一出口、yml 路由、前缀剥离、Agent/Graph/Runtime 路由限流（:8080） | 独立 |
| `echannel-agent-web` | 前端控制台（Vue 3 + Vite + TS，:5173），默认 SSE `/chat/stream`，`VITE_AGUI_ENABLED=true` 切 AG-UI | 独立构建 |

依赖方向：`app -> runtime -> {model, tools} -> core`，`graph -> core`，`app -> graph 走 A2A`。core 不依赖任何上层；rdmp 与 gateway 不反向依赖。

## 内网演示（推荐入口）

目标：单机内网演示「需求平台 + Agent 控制台 + 统一网关」，不接外部模型服务。

### 1. 建库（仅首次）

```bash
mysql -h127.0.0.1 -uroot -p < scripts/mysql/01_schema.sql
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/02_dict_init.sql
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/03_dict_item_version.sql          # 幂等
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/04_requirement_project_id_nullable.sql  # 幂等，旧库补迁移
```

脚本序列固定为 `01 → 02 → 03 → 04`：01 建表（`project_id` 已为可空）、02 初始化三类需求字典、03 补字典项版本列、04 对旧库把 `project_id` 改可空并清理 `PROJECT_STATUS` 字典（幂等，新库执行只输出跳过提示）。

默认库名 `rdmpdb`、账号 `root`；联调环境用 `RDMP_DB_URL` / `RDMP_DB_USER` / `RDMP_DB_PASSWORD` 覆盖（`echannel-agent-rdmp/src/main/resources/application.yml:10-14`）。

### 2. 一键启动五进程（+ 可选前端）

```powershell
# Windows（推荐）
powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1                    # gateway 8080 + app 8081 + runtime 8082 + rdmp 8084 + graph 8085
powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -WithWeb -Agui     # 另起前端 5173，切到 AG-UI 事件流
powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -Embedded          # 回滚：仅三进程（gateway/app/rdmp），app 内嵌运行时 + 同步 /chat
powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -SkipBuild         # 复用已打包 jar
powershell -ExecutionPolicy Bypass -File scripts/demo-up.ps1 -Stop

# Linux / macOS / Git Bash
bash scripts/demo-up.sh up local --web
bash scripts/demo-up.sh down
```

电脑没有 MySQL 时，rdmp 进程仍能启动，但接口会报错；`-WithWeb` 前需先在 `echannel-agent-web` 执行 `npm install`。

### 3. 访问与演示顺序

| 入口 | 地址 |
| --- | --- |
| 前端控制台 | http://localhost:5173 （对话 / 状态 / 需求 / 字典） |
| 网关健康 | http://localhost:8080/actuator/health |
| Agent 接入健康 | http://localhost:8081/actuator/health |
| 问答运行时健康 / AgentCard | http://localhost:8082/actuator/health · http://localhost:8082/.well-known/agent-card.json |
| 需求平台健康 | http://localhost:8084/actuator/health |
| 工作流健康 / AgentCard | http://localhost:8085/actuator/health · http://localhost:8085/.well-known/agent-card.json |

网关路由：`/api/agent/** → 8081`、`/api/runtime/** → 8082`、`/api/graph/** → 8085`、`/api/rdmp/** → 8084`，统一 `StripPrefix=2`；三个 Agent 前缀均计入令牌桶限流。

建议演示路径：对话（Mock 回答 + 脱敏/L2 拦截）→ 状态（运行摘要/工具/审批）→ 需求（新建 → 提交评审 → 审批通过 → 启动开发 → 验收 → 关闭）→ 字典（改文案不发版）。

审批通过只在需求平台内完成状态流转（REVIEWING→SCHEDULED），不向其他服务发起任何调用。

### 4. 演示环境边界（务必知悉）

- **无鉴权**：操作人取请求头 `X-User-Id`，可伪造；`reviewer` 审批人校验（错误码 1008）是防误操作的**软约束**，不是安全边界。
- **仅限内网**：网关与 rdmp 的 CORS 全放行，禁止公网暴露。
- **数据可重置**：演示库为独立 `rdmpdb`，需要重来时可 DROP 后重跑 01/02/03。
- **不接真模型时**：`local` profile 用 Mock 模型 + 内存会话，零外部依赖；要真模型改 `-Profile newland`（需 `NEWLAND_AUTH_TOKEN`）。

## 启动

先打包（app 各通道共用同一个 jar；rdmp 与 gateway 各自独立打包）：

```bash
mvn -q -DskipTests package
```

### 后端各模型通道

每个通道一个 Spring profile（`application-<profile>.yml`），用 `--spring.profiles.active=<profile>` 切换；密钥一律走环境变量，不写入配置文件。**`application.yml` 默认 `active: newland`，即无参启动即内部模型。**

| profile | 通道 | 端点 / 模型 | 需要的环境变量 |
| --- | --- | --- | --- |
| **`newland`（默认）** | 内部模型 | `` / `newland-coding` | `NEWLAND_AUTH_TOKEN` |
| `agnes` | agnes | `https://api.agnes-ai.cn/v1` / `agnes-3.0-flash` | `AGNES_API_KEY` |
| `local` | Mock（离线、零外部依赖） | 本地模拟（无独立 yml，走 `application.yml` 的 `provider=mock`） | 无 |
| `prod` | DashScope + Redis 会话 | 阿里云 / `qwen-plus` | `DASHSCOPE_API_KEY`（+ Redis 连接） |
| —（无独立文件） | Ollama | 本地 `http://localhost:11434` / `qwen2.5:7b` | 无，`--agent.model.provider=ollama` 启动 |

```bash
# 1. 内部模型 newland（默认 profile；NEWLAND_AUTH_TOKEN 已配置用户环境变量，新开终端自动继承）
java -jar echannel-agent-app/target/echannel-agent.jar

# 2. agnes（AGNES_API_KEY 已在用户环境变量中）
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=agnes

# 3. Mock 模型（离线开发 / 跑冒烟脚本，不依赖任何外部服务）
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=local

# 4. 生产（DashScope + Redis）
export DASHSCOPE_API_KEY=sk-xxx
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=prod
```

可选覆盖（均有默认值，一般不用设）：

- newland：`NEWLAND_BASE_URL` / `NEWLAND_MODEL` / `NEWLAND_TIMEOUT_MS`（默认 3000000ms）
- agnes：`AGNES_BASE_URL` / `AGNES_MODEL`
- ollama：`OLLAMA_BASE_URL`

输出上限（对话回答长度）：`agent.model.max-tokens` 默认 1024，`newland` profile 在 `application-newland.yml` 里设为 **4096**——该通道模型必先输出思维链，1024 会被思维链吃光、正文为空（历史故障见 `openspec/changes/model-truncation-empty-reply`）。截断时通道会用 `agent.model.newland.retry-max-tokens`（默认 8192）自动重试一次，但首次调用耗时超过 `agent.model.newland.retry-budget-ms`（默认 90000）就不再重试，直接给「回答被截断」提示。

单轮超时：`agent.dialogue.timeout-seconds`（默认 180，收敛到 30~600）。该通道单次答复实测 21~71 秒，整轮写死 90 秒会把正常回答判成「模型服务不可用」。以上配置改后都需重启进程。

多通道并行演示时用 `--server.port` 区分端口，例如：

```bash
java -jar echannel-agent-app/target/echannel-agent.jar                                                          # newland（默认）-> 8081
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=agnes   --server.port=8082  # agnes   -> 8082
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=local   --server.port=8083  # mock    -> 8083
```

所有通道只作为 `RawModelGateway` 装配，出网内容统一经 `GuardedModelGateway` 逐条守门（L2 拦截、脱敏、体积上限、审计无旁路）。

### 前端

```bash
cd echannel-agent-web
npm install
npm run dev
```

访问 `http://localhost:5173`，Vite 会把 `/api` 代理到后端网关 `http://localhost:8080`（网关再按前缀转发到 8081 / 8084）；要对接其他网关实例，改 `vite.config.ts` 的代理目标即可。

## 关键配置

`echannel-agent-app/src/main/resources/application.yml`：

| 配置项 | 默认 | 说明 |
| --- | --- | --- |
| `agent.model.provider` | `mock` | `mock` / `dashscope` / `ollama` / `agnes` / `newland` |
| `agent.guard.default-class` | `L1` | 默认数据分级；调成 `L2` 即全拦截 |
| `agent.guard.max-payload-bytes` | `32768` | 单次出网体积上限 |
| `agent.session.store` | `memory` | `memory` / `redis` |
| `agent.conversation.retention-days` | `7` | 历史对话保留天数（按会话最后活跃时间） |
| `agent.conversation.max-sessions` | `50` | 每用户最多保留的会话数，超出淘汰最久未活跃的 |
| `agent.conversation.max-turns` | `50` | 每会话最多保留的轮次数 |
| `agent.conversation.snippet-length` | `60` | 历史列表末条摘要的字符数 |
| `agent.approval.timeout-minutes` | `10` | 审批超时，超时默认拒绝 |

生产 profile：`--spring.profiles.active=prod`，切换到 DashScope + Redis。各模型通道的完整启动命令见上文[「启动 → 后端各模型通道」](#后端各模型通道)。

## 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/chat` | 同步对话 |
| POST | `/api/v1/chat/stream` | 流式对话（SSE），实时推送「思考过程」与最终结果 |
| GET | `/api/v1/admin/health/summary` | 运行摘要 |
| GET | `/api/v1/admin/tools` | 工具清单与权限 |
| GET | `/api/v1/admin/approvals` | 待审批列表 |
| POST | `/api/v1/admin/approvals` | 提交审批 |
| POST | `/api/v1/admin/approvals/{id}/decide` | 审批决策 |
| GET | `/actuator/health` | 健康检查 |

请求头可选：`X-Trace-Id`、`X-Task-Id`、`X-User-Id`。缺省时自动生成。显式传入 `X-Task-Id` 时，以 `(X-User-Id, sessionId, X-Task-Id)` 复用已完成轮次的结果，避免重试或流式中断造成重复写入。

### 思考过程展示（SSE）

前端对话默认走 `POST /api/v1/chat/stream`（`text/event-stream`），发送后立即展开「思考过程」折叠区，逐条追加阶段摘要与耗时；收到 `result` 帧后自动收起过程、展示最终正文，用户仍可点击「思考过程」手动展开回看，历史会话默认收起。加载文案随最新阶段更新。

| 事件帧 | 数据 | 说明 |
| --- | --- | --- |
| `thinking` | `{"seq":1,"phase":"UNDERSTAND","summary":"正在理解你的需求","elapsedMs":0}` | 阶段进展；`phase` 为 `UNDERSTAND` / `PLAN` / `ACT` / `OBSERVE` / `ANSWER` |
| `result` | 与 `POST /api/v1/chat` 的 `data` 同构（`ChatResponse`） | 最终回答、`status`、`steps` 等 |
| `error` | `{"message":"...","traceId":"..."}` | 可读错误文案与追踪号 |

响应头带 `Cache-Control: no-cache`、`X-Accel-Buffering: no`，每 15 秒发送心跳注释帧，超时为 `agent.dialogue.timeout-seconds + 30s`；网关 `/api/agent/**` 原样透传流。

展示边界：仅推送用户可理解的阶段动作摘要（与 `AgentReply.steps()` 同源、最多 5 条），不返回原始思维链、系统提示词、内部工具标识或敏感入参原文。`POST /api/v1/chat` 同步契约不变。

向下兼容：仅在未收到任何 `thinking` 帧的连接失败时自动回退同步 `/chat`；已收到阶段帧后再中断则不自动重放可能已执行的写操作，展示可读错误与 `traceId`，用户手动重试沿用同一 `X-Task-Id`，命中服务端幂等不产生二次写入。

```bash
curl -N -X POST -H "Content-Type: application/json" -H "X-User-Id: web-console" \
  -d '{"sessionId":"sess-1a2b3c4d","input":"你好"}' \
  "http://localhost:8080/api/agent/api/v1/chat/stream"
```

### 对话历史

对话历史与运行时会话分开存放，保留 7 天，供前端侧栏浏览与续问；同步与流式对话共用同一编排与历史写入。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/conversations?limit=20&before=<毫秒>` | 会话列表，按最近活跃倒序；存储不可用时 `available=false` |
| GET | `/api/v1/conversations/{sessionId}` | 会话详情，按时间正序返回每轮用户输入与助手结果 |
| PATCH | `/api/v1/conversations/{sessionId}` | 重命名，请求体 `{"title":"渠道酬金对账"}` |
| DELETE | `/api/v1/conversations/{sessionId}` | 删除会话（幂等） |

历史按 `X-User-Id` 隔离；网关需剥离外部同名头并注入可信用户标识，否则所有请求都会落到同一个 `anonymous`/`web-console` 用户。

```bash
curl -s -H "X-User-Id: web-console" "http://localhost:8081/api/v1/conversations?limit=20"
curl -s -H "X-User-Id: web-console" "http://localhost:8081/api/v1/conversations/sess-1a2b3c4d"
curl -s -X PATCH -H "Content-Type: application/json" -H "X-User-Id: web-console" \
  -d '{"title":"渠道酬金对账"}' "http://localhost:8081/api/v1/conversations/sess-1a2b3c4d"
curl -s -X DELETE -H "X-User-Id: web-console" "http://localhost:8081/api/v1/conversations/sess-1a2b3c4d"
```

历史保存在 Redis（未起 Redis 时对话仍可用，历史接口降级为空列表）。

## 需求审批 Graph 工作流（:8085）

用 Spring AI Alibaba Graph Core `StateGraph` 落地四阶段确定性流程，与 RDMP 数据同源：

`submit → analyze → approval_opinion → [HITL 中断] → persist`

- **入口**：REST `POST /api/v1/workflows/requirements`（提交）、`GET /api/v1/workflows/requirements/{workflowId}`（查看）、`POST /api/v1/workflows/requirements/{workflowId}/decision`（决策）；经网关为 `/api/graph/api/v1/workflows/requirements/**`。A2A 1.0 `POST /a2a`（`SendMessage` / `GetTask`），AgentCard 在 `GET /.well-known/agent-card.json`，协议版本 `1.0`。
- **中断点**：`approval_opinion` 之后 `interruptBefore("persist")`，审批人可 `APPROVE` / `MODIFY` / `REJECT`；恢复仅执行中断后阶段，`REJECT` 不写业务库。
- **检查点**：`graph.checkpoint.type=file`（默认 `./data/graph-checkpoints`），可切 `memory`；以流程实例标识 `workflowId` 作为 checkpoint `threadId` 与落库幂等键，服务重启后仍可恢复。
- **MCP 工具面（rdmp :8084）**：`rdmp_requirement_search`（只读）、`rdmp_requirement_write_opinion`（写）、`rdmp_requirement_persist`（写，事务 + 幂等）。`McpToolAuthorization` 校验 `X-User-Id`、`X-Trace-Id` 必填，写工具须 `X-Allowed-Tools` 显式包含工具名；Graph 侧 `NodeToolPermissions` 按节点最小化绑定（分析节点只读，落库节点仅写工具），形成双侧默认拒绝。
- **编排式分析委托**：`analyze` 与 `review_precheck` 节点经 A2A 1.0 按 runtime AgentCard 的 `requirement_analysis` 技能委托独立 AgentScope 问答服务产出结构化分析（`status`/`summary`/`risks`/`suggestions`/`taskId`），以 `workflowId` 派生确定性任务标识、空写授权，委托前先 `GetTask` 复用已完成结果（runtime 任务状态落 `agent.a2a.task-store-dir`，默认 `./data/a2a-tasks`），再按需轮询；委托成功后仍补一条本地历史需求参考。失败时进入可读 `FAILED` 并保留检查点与任务标识，写工具被拒返回 `auth-required` 并提示「需要写操作授权」。`agent.a2a.delegate-enabled=false` 回退本地只读查询，`agent.a2a.runtime-url`（默认 `http://localhost:8082`）与 `agent.a2a.delegate-timeout-ms`（默认 `15000`）可覆盖。
- **失败口径**：查询/落库/委托失败返回可读中文与 `traceId`，不暴露异常类名或内部地址，不声称已创建需求。

```bash
# A2A 提交并触发 HITL 中断
curl -s -X POST -H "Content-Type: application/json" -H "X-User-Id: reviewer" \
  -d '{"jsonrpc":"2.0","id":1,"method":"SendMessage","params":{"protocolVersion":"1.0","action":"submit","workflowId":"wf-demo-1","title":"渠道酬金对账需求","description":"新增对账审批流程"}}' \
  http://localhost:8085/a2a

# 批准落库（WRITE 默认拒绝，需显式授权）
curl -s -X POST -H "Content-Type: application/json" -H "X-User-Id: reviewer" \
  -H "X-Allowed-Tools: rdmp_requirement_persist" \
  -d '{"jsonrpc":"2.0","id":2,"method":"SendMessage","params":{"protocolVersion":"1.0","action":"decide","workflowId":"wf-demo-1","decision":"APPROVE","opinion":"同意"}}' \
  http://localhost:8085/a2a
```

## A2A / AG-UI 协议分工

- **服务间 A2A 1.0**：`echannel-agent-app` 通过统一 `A2aClient`（`HttpJsonRpcA2aClient`）调用独立问答运行时；`echannel-agent-graph` 同样经 `A2aClient` 按对端 AgentCard 委托运行时做只读需求分析，app 不直接调用 graph。请求透传 `X-User-Id` / `X-Trace-Id` / `X-Task-Id` / `X-Allowed-Tools`；被调服务在自身守门链路重新校验，不因「来自内部服务」放宽写授权。两侧 AgentCard 仅声明已实现的 `JSONRPC` 绑定；实现位于 `echannel-agent-core` 的 `A2aProtocol` / `A2aClient`，无第三方 SDK 依赖，后续可只替换适配层。
- **前端 AG-UI**：`POST /api/runtime/agui`（网关转发至 :8082 `/agui`）输出 SSE 帧 `RUN_*` / `REASONING_MESSAGE_*` / `TOOL_CALL_*` / `TEXT_MESSAGE_*` / `CUSTOM` / `RUN_FINISHED`，仅推送面向用户的中文摘要；写操作待确认通过 `RUN_FINISHED.outcome.interrupts[]` 呈现，前端展示批准/驳回控件并以同一 `threadId` 带 `resume[]` 恢复。
- **开关与回滚**：前端 `VITE_AGUI_ENABLED=true` 切 AG-UI，默认保持既有 `/api/v1/chat/stream`；后端 `agent.runtime.mode=embedded` 回退到 app 内嵌运行时，配合 `scripts/demo-up.ps1 -Embedded` 回退三进程。

## 验收

```bash
mvn -q test
# 冒烟的脱敏断言依赖 mock 的确定性输出，需先以 local profile 起一个 mock 实例：
#   java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=local --server.port=8083
AGENT_BASE=http://localhost:8083 bash scripts/e2e-smoke.sh
# PowerShell：$env:AGENT_BASE="http://localhost:8083"; powershell -File scripts/e2e-smoke.ps1
```

前端：

```bash
cd echannel-agent-web
npm run typecheck
npm run build
```

## 安全设计落地位置

| 机制 | 代码位置 |
| --- | --- |
| 默认拒绝 | `ToolRegistry`，未注册工具抛 `ToolNotAllowedException` |
| 出网守门 | `GuardedModelGateway`，模型调用唯一入口 |
| L2 拦截 | `DefaultDataClassifier` + `DefaultGatekeeper` |
| 脱敏 | `DefaultMasker`（手机号/证件/银行卡/JWT/AK/内网 IP/邮箱） |
| 审计 | `AuditLogger`，只记哈希与元数据，不记原文 |
| 审批 | `ApprovalService`，`pending -> approved/rejected/expired` |
| 链路追踪 | `TraceIdFilter` + `TraceContext` |

## 与 v2.0 方案的差异

| 项 | 方案 | 当前实现 |
| --- | --- | --- |
| JDK | 17 | **21**（用户指定，满足 17+ 要求） |
| 模型 | DashScope 主 + Ollama 备 | 已实现 mock / DashScope / Ollama / agnes / newland 五通道，默认 Mock 便于离线开发 |
| 多 Agent | 同进程 Supervisor + Worker | 未实现：原任务包执行与判分已下线（`openspec/changes/remove-p3-task-package`），`/api/v1/tasks/run` 返回 404 |
| AgentScope 适配 | 单独适配层 | **已接入**：`AgentScopeDialogueRuntime`（`@Primary`）用 `ReActAgent` 承载多轮「理解—决策—执行—复核」，模型经 `AgentScopeModelAdapter` 回到 `GuardedModelGateway`，工具经 `AuthorizingAgentTool` 统一授权；版本 `io.agentscope:agentscope-core:2.0.5`，Jackson 2.x 与 Boot 4 的 Jackson 3.x 并存（`JacksonCoexistenceTest` 兜底） |

### 对话运行时与依赖说明

- 对话链路：`ChatController` / `ChatStreamController` → `ChatTurnOrchestrator`（共享编排与幂等）→ `AgentScopeDialogueRuntime` → `AgentScopeModelAdapter` → `GuardedModelGateway` → 模型通道。
- 记忆：不启用 AgentScope 自带持久化，历史每轮从 `SessionStore` 取最近 `historyRounds×2` 条折成消息；工具实际入参回写 `DialogueSlots`，跨轮继承「刚才的标题」。
- 授权：`READ_ONLY` 直接放行，写操作必须在请求 `allowedTools` 里显式出现；被拒不会执行任何写入，用户看到的是「需要先授权」提示。
- 响应新增可选字段 `status`（`COMPLETED`/`NEEDS_CLARIFICATION`/`DEGRADED`）、`steps`（中文动作摘要）、`clarification`（待确认字段），旧字段名与语义不变。
- **构建前置**：`io.agentscope:agentscope-core:2.0.5` 需能从私服 `echannel_virtual` 解析；私服未代理时，本地可临时用只声明 `mirrorOf=central` 的 settings 从中央仓拉取（见 `design.md` Risks 第 1 条）。

## 尚未实现（按 P0 清单）

- 审计落库（当前输出到 `AUDIT` logger）
- 脱敏可逆映射表
- 审批落库与消息通知

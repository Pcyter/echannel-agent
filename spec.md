# echannel-agent 内网演示产品需求规格（spec.md）

## 1. 文档信息

| 项 | 值 |
|---|---|
| 文档名称 | echannel-agent 内网演示产品需求规格 |
| 版本 | V1.0 |
| 日期 | 2026-12-22 |
| 状态 | 草案（基于仓库现状与已确认决策，待评审） |
| 作者 | spec-pm（产品经理子智能体） |
| 适用仓库 | `echannel-agent`（JDK 21 + Spring Boot 4.0.8，Maven 多模块 + Vue 3 前端） |
| 事实基线 | git HEAD `3ab980a`；工作区含未提交在途变更（见 §8.3） |
| 主要来源 | `README.md`、`docs/ARCHITECTURE.md`、`docs/需求平台管理-功能需求文档.md`（RDMP-FRD-001 V1.4）、`docs/rdmp-deliverables/1~14`、`scripts/*`、`.ai-collab/*`、各模块源码、`openspec/changes/remove-gateway-view-agent-rate-limit/*` |

**修订记录**

| 版本 | 日期 | 变更 |
|---|---|---|
| V1.0 | 2026-12-22 | 初稿：基于项目现状与近期已确认决策（内网演示定位、模型通道、验证基线、AI 协作治理）编写 |

---

## 2. 背景与目标

### 2.1 背景

`echannel-agent` 是电子渠道 Agent 能力底座（P0），把「模型调用 + 工具调用 + 数据守门 + 会话 + 审批 + 多 Agent 编排」封装为统一 HTTP 能力；`echannel-agent-rdmp` 是独立运行的需求平台管理（RDMP），支撑项目 → 需求 → 审批 → 归档全生命周期；`echannel-agent-gateway` 是统一后端出口。前端 `echannel-agent-web` 作为统一 shell 将 Agent 控制台与 RDMP 业务视图组合到一起。

### 2.2 场景定位：内网演示（非生产）

本期目标是在**单机内网环境**演示「需求平台 + Agent 控制台 + 统一网关」的端到端能力，并明确以下边界：

- **已明确不做鉴权**：身份使用请求头 `X-User-Id` 软约束，操作留痕；`reviewer` 审批人校验（错误码 1008）只是防误操作的**软约束**，不是安全边界。
- **仅限内网**：网关与 rdmp 的 CORS 均全放行（且 `allowCredentials(true)`），禁止公网暴露。
- **两种演示模式**：
  - 离线 `local`：Mock 模型 + 内存会话，零外部依赖；`scripts/demo-up.ps1` / `demo-up.sh` 默认以此启动。
  - 内部模型 `newland`：真实对话，需环境变量 `NEWLAND_AUTH_TOKEN`；`echannel-agent-app/src/main/resources/application.yml` 的 `spring.profiles.active` 默认即为 `newland`（无参启动走内部模型）。
- **已实测 newland 可正常对话**：`model/ping` 返回 `newland-coding`、经网关 `/api/agent/api/v1/chat` 两轮同会话成功、前端对话返回真实模型四段式输出。

### 2.3 演示目标（要证明什么）

1. **Agent 底座可闭环**：对话 → 出网守门（L1/L2 分级、脱敏、体积上限）→ 模型通道 → 审计（只记哈希与元数据），L2 拦截与异常可降级且不泄露原文。
2. **多 Agent 任务包可回放、可判分**：`POST /api/v1/tasks/run` 以 TaskPackage JSON 为输入，串行扇出（上限 3），`TaskEvaluator` 100 分起扣；响应含各 worker 的 evidence/confidence/actions 与整体 evaluation。
3. **需求全生命周期线上化**：项目 → 需求两级结构；创建、编号当日自增、分页过滤、详情字典翻译、字段级 diff + 乐观锁、8 状态机流转、评论、历史、统计、字典管理、错误码 1001-1010。
4. **需求与 Agent 打通**：审批通过后 rdmp 经 Feign 异步回调 app 执行 P3 任务包（失败降级不阻塞审批）；并具备对话式需求管理（需求与项目共 6 工具，必经大模型整理 JSON）。
5. **统一出口与可观测**：前端只面对网关 :8080；网关 yml 路由（只读）、StripPrefix=2、服务端 30s 探活、`/api/v1/gateway/health`（与基线 `/routes`）、Trace/User 头透传。
6. **AI 协作治理可落地**：`.ai-collab` 四角色、S/M/L 档位、门禁体系、任务四件套；`openspec` 变更流程在途验证。

### 2.4 演示成功标准（摘要，可验证）

- 通过 `scripts/demo-up.ps1 -WithWeb`（或 `scripts/demo-up.sh up local --web`）启动后，前端 `:5173`、网关健康 `:8080`、rdmp 健康 `:8084`、Agent 健康 `:8081` 均可达。
- `scripts/e2e-smoke.ps1`（app 8 段）全通过；`scripts/smoke-rdmp.sh` 19/19 通过。
- 经网关端到端 25 项断言通过（含审批回调 `packageId=REQ-...-V3` 日志确认）；浏览器全视图走查通过且控制台 0 error。
- `newland` 模式：`GET /api/v1/admin/model/ping` 返回 `newland-coding`；经网关 `/api/agent/api/v1/chat` 两轮同会话成功；前端对话返回真实模型四段式输出。
- 演示数据可重置：DROP `rdmpdb` 后重跑 `scripts/mysql/01_schema.sql`、`02_dict_init.sql`、`03_dict_item_version.sql`（03 幂等）。

---

## 3. 用户与使用场景

### 3.1 用户角色

| 角色 | 说明 | 主要操作 | 身份与约束 |
|---|---|---|---|
| 演示观众 | 观看内网演示，关注端到端闭环与守门效果 | 不直接操作 | — |
| 演示操作者 / 讲解者 | 在控制台完成全流程演示，可切换当前用户模拟不同角色 | 对话、状态查看、需求/项目/字典/网关视图操作 | 无鉴权；`X-User-Id` 可任意设置（前端需求页写入 `localStorage['rdmp.userId']`） |
| 需求提出人（reporter） | 提出需求 | 创建需求、评论、查询 | 创建时 `reporter` 取 `X-User-Id` |
| 需求负责人（owner） | 承接需求 | 编辑、推进状态流转、评论 | 无额外约束（软约束） |
| 审批人（reviewer） | 评审通过/打回 | `approve` / `reject`、评论 | 软约束 1008：`reviewer` 非空须等于 `X-User-Id`；为空须 `X-User-Id != reporter` |
| 项目管理员 | 项目的主人 | 创建/归档项目、查看统计 | 无额外约束（软约束） |
| 字典维护人 | 枚举配置维护 | 字典项增删改、启停 | 无额外约束（软约束） |
| 平台运维 / 开发者 | 本机或内网交付与排障 | 建库、启动脚本、模型 token、跑冒烟、查日志 | 环境变量与脚本权限 |
| 自动化调用方 | curl / 脚本 / 前端 | 经网关调用 Agent / RDMP HTTP 接口 | `X-User-Id` 缺省 `anonymous` |

### 3.2 典型演示路径（主路径）

1. **建库与启动**：执行 3 个 MySQL 脚本；`scripts/demo-up.ps1 -WithWeb`（默认 `local`）或 `-Profile newland`；确认网关健康聚合两目标 UP。
2. **对话与守门**：对话视图输入含手机号/`secret_key=...` 的内容，验证脱敏（`138****5678`）与 L2 拦截（`degraded=true`）；`newland` 模式验证真实模型四段式输出；状态视图查看运行摘要、工具清单（5 个）、待审批并操作审批。
3. **需求主链**：新建需求（`REQ-YYYYMMDD-XXXX`，DRAFT）→ 提交评审（REVIEWING）→ 切换为 `reviewer` 审批通过（SCHEDULED；触发 Feign 异步回调 app，日志确认 `packageId=REQ-...-V3`）→ 启动开发 → 验收通过（写 `acceptDate`）→ 关闭（CLOSED/归档）。查看字段编辑 diff、评论、历史时间线、统计卡片。
4. **项目**：新建项目（编码校验）→ 列表/归档确认 → 详情查看 8 状态计数；验证归档项目下新建/流转返回 1003、查询/评论仍可用。
5. **字典**：查看 4 类字典 → 修改 label/color（历史语义不变）→ 删除被引用项被拒（1009）→ 启停。
6. **网关**：查看只读路由与探活状态（UP/DOWN、最近探测时间）；网关不可达时前端统一提示「网关请求失败」（无直连兜底）。**注意**：网关只读页与 `/routes` 存在在途变更（见 §8.3），演示前须完成收口或回退。
7. **可选增强**：对话式 RDMP 工具调用（必经大模型整理 JSON，6 工具集：需求 create/query/approve + 项目 create/query/archive；只读默认放行，4 个 WRITE 工具需 `allowedTools` 显式授权；需配置真实模型通道）；app 离线时审批照常成功并在需求历史留下 `CALLBACK` 降级备注。

### 3.3 关键用户故事（示例）

- 作为演示操作者，我希望用一条命令启动网关、app、rdmp 与前端，以便在单机内网快速演示。
- 作为审批人，我希望非审批人执行审批时被 1008 拒绝且需求状态不变。
- 作为项目管理员，我希望归档项目后其下需求禁止新建与流转，但历史与评论仍可查看。
- 作为字典维护人，我希望修改字典 label 后历史记录中的枚举语义不变。
- 作为讲解者，我希望审批通过后自动拉起 Agent 任务包，且 app 离线不影响审批成功。
- 作为安全讲解者，我希望密钥类输入在出网前被拦截，手机号等敏感信息被脱敏，审计只记录哈希与元数据。

---

## 4. 范围

### 4.1 In Scope

- 内网单机演示部署与启停脚本（`scripts/demo-up.ps1` / `scripts/demo-up.sh`、`scripts/mysql/*`）。
- **Agent**：对话（守门/脱敏/L2 拦截/审计日志/会话）、运行摘要、工具清单、审批（内存态）、P3 任务包执行与判分、模型通道（mock / dashscope / ollama / agnes / newland；以 `local` 与 `newland` 演示为主）、对话式需求管理 6 工具（已实现，工具调用必经大模型整理 JSON）。
- **RDMP**：项目、需求、编号、分页/详情、编辑 diff + 乐观锁、8 状态机流转、评论、历史、统计、字典、错误码、审批回调、自有 MySQL。
- **网关**：yml 路由与 StripPrefix、只读 `/api/v1/gateway/health`（基线含 `/routes`，在途计划下线）、服务端 30s 探活、Trace/User 头透传；在途的 Agent 路由令牌桶限流。
- **前端控制台**：六视图（网关只读视图在途计划移除）、统一请求出口、Element Plus、无路由库/无 pinia；在途的请求超时与 429 提示。
- **AI 协作治理**：`.ai-collab` 四角色、S/M/L 档位、门禁流水线、任务四件套；`openspec` 变更流程。
- **验证基线**：`scripts/e2e-smoke.ps1`、`scripts/smoke-rdmp.sh`、交付物 1~14、浏览器与 UAT 测试报告。

### 4.2 Out of Scope（本期明确不做）

- 鉴权、登录、RBAC、多租户、组织架构；`X-User-Id` 真校验（仅软约束）。
- 公网暴露与生产级安全加固；收紧 CORS（当前全放行 + `allowCredentials(true)`）。
- 审批落库、审批并发原子化、消息通知。
- 审计落库、脱敏可逆映射表。
- 真实多轮 ReAct、AgentScope 适配、P3 并发扇出与降级回退、30 条任务包评测样本。
- 需求/项目/评论删除接口（P2 延后）；项目编辑/恢复、优先级分布（F02）、评论删除（D03）；需求创建幂等键。
- 可配置工作流引擎（状态机硬编码；字典只提供展示文案与颜色，不参与流转判定）。
- 网关高可用、分布式限流、注册中心（Nacos）、完整鉴权/熔断中间件、路由在线 CRUD/数据库持久化。
- Docker 全模块镜像（Dockerfile 仅覆盖 app）与 CI 流水线。
- 附件上传、@提醒、消息通知、字典独立 AUDIT 通道（Q6 本期不接）。

---

## 5. 系统拓扑与外部依赖

### 5.1 运行拓扑

```text
浏览器（前端控制台 :5173，Vue3 + Vite）
  |  /api/**  （Vite proxy -> http://localhost:8080；或 VITE_GATEWAY_URL 指定的网关）
  v
后端网关 echannel-agent-gateway（:8080）
  |-- /api/rdmp/**  (StripPrefix=2) --> rdmp（:8084） --MySQL--> rdmpdb（:3306）
  |                                       `-- Feign 异步回调（失败降级不阻塞审批）--> app（:8081）
  `-- /api/agent/** (StripPrefix=2) --> app（:8081） --守门--> 模型通道（newland 默认 / local Mock 等）
网关 -- 30s 轮询各上游 /actuator/health --> rdmp / app
```

| 服务/进程 | 端口 | 说明 | 关键配置/入口 |
|---|---|---|---|
| 前端 `echannel-agent-web` | 5173 | Vue 3 + Vite + TS + Element Plus；顶栏六视图；Vite proxy `/api` → 8080 | `echannel-agent-web/vite.config.ts`、`src/App.vue` |
| 后端网关 `echannel-agent-gateway` | 8080 | yml 路由 + StripPrefix=2 + 服务端探活 + Trace/User 透传；`/api/v1/gateway/*` 只读接口 | `echannel-agent-gateway/src/main/resources/application.yml` |
| Agent 启动模块 `echannel-agent-app` | 8081 | 对话/管理/P3/对话式需求；默认 profile `newland`；演示脚本默认 `local` | `echannel-agent-app/src/main/resources/application.yml` |
| 需求平台 `echannel-agent-rdmp` | 8084 | 项目/需求/流转/评论/历史/统计/字典；Feign 回调 app | `echannel-agent-rdmp/src/main/resources/application.yml` |
| MySQL 8 | 3306 | RDMP 自有库 `rdmpdb`（7 张表） | `scripts/mysql/01_schema.sql`、`02_dict_init.sql`、`03_dict_item_version.sql` |

**路由与转发规则**（`echannel-agent-gateway/src/main/resources/application.yml`）：

- `/api/rdmp/**` → `http://localhost:8084`，`StripPrefix=2`（例：`/api/rdmp/api/v1/requirements` → `8084/api/v1/requirements`）。
- `/api/agent/**` → `http://localhost:8081`，`StripPrefix=2`。
- 网关移除上游 `Access-Control-Allow-Origin` / `Access-Control-Allow-Credentials`，避免与网关自身 CORS 叠加。
- `GuardedModelGateway` 是唯一模型出网口；Raw 模型通道不暴露为 `@Primary` Bean。

### 5.2 模型通道

| profile | 通道 | 端点 / 模型 | 鉴权 / 环境变量 | 会话 | 说明 |
|---|---|---|---|---|---|
| `newland`（`application.yml` 默认 active） | 内部模型（Anthropic Messages 协议） | `http://172.32.150.226:4000` / `newland-coding` | `NEWLAND_AUTH_TOKEN`（`Authorization: Bearer`）+ `anthropic-version: 2023-06-01` | memory（默认）；`prod` 切 Redis | connect 10s；读超时默认 `3000000ms`；可选 `NEWLAND_BASE_URL` / `NEWLAND_MODEL` / `NEWLAND_TIMEOUT_MS`。**已实测可正常对话** |
| `local`（演示脚本默认） | Mock（离线、零外部依赖） | 本地模拟（无独立 yml，走 `application.yml` 的 `provider: mock`） | 无 | memory | 输出标注 `[MOCK]`；冒烟脱敏断言依赖其确定性输出 |
| `agnes` | agnes（Anthropic Messages 协议） | `https://api.agnes-ai.cn/v1` / `agnes-3.0-flash` | `AGNES_API_KEY`（`x-api-key`） | memory | 客户端裸 RestClient，无显式超时 |
| `prod` | DashScope + Redis 会话 | `https://dashscope.aliyuncs.com/compatible-mode/v1` / `qwen-plus` | `DASHSCOPE_API_KEY` + Redis | redis | 客户端裸 RestClient，无显式超时 |
| —（无独立 yml） | Ollama | `http://localhost:11434` / `qwen2.5:7b` | 无；`--agent.model.provider=ollama` | memory | 客户端裸 RestClient，无显式超时 |

> 说明：`application.yml` 同时存在 `spring.profiles.active: newland` 与 `agent.model.provider: mock`；`application-newland.yml` 将 `provider` 覆盖为 `newland`。因此无参启动走 `newland`；`scripts/demo-up.*` 默认传 `--spring.profiles.active=local` 走 Mock + 内存会话。

### 5.3 环境变量与关键配置

| 变量 / 配置 | 默认 | 用途 | 位置 |
|---|---|---|---|
| `NEWLAND_AUTH_TOKEN` | 空（必填才可调用） | 内部模型 Bearer 鉴权 | `echannel-agent-app/src/main/resources/application.yml`、`application-newland.yml` |
| `NEWLAND_BASE_URL` / `NEWLAND_MODEL` / `NEWLAND_TIMEOUT_MS` | `http://172.32.150.226:4000` / `newland-coding` / `3000000` | newland 覆盖项 | 同上 |
| `RDMP_DB_URL` / `RDMP_DB_USER` / `RDMP_DB_PASSWORD` | `jdbc:mysql://localhost:3306/rdmpdb?...` / `root` / `123456` | rdmp 数据源（联调环境覆盖） | `echannel-agent-config/src/main/resources/config/datasource.yml` |
| `AGENT_APP_BASE_URL` | `http://localhost:8081` | rdmp Feign 回调 app 地址 | `echannel-agent-rdmp/src/main/resources/application.yml` |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | `127.0.0.1` / `6379` / 空 | app Redis（prod 会话） | `echannel-agent-config/src/main/resources/config/redis.yml` |
| `AGENT_BASE` | `http://localhost:8081` | 冒烟脚本目标地址 | `scripts/e2e-smoke.sh/.ps1` |
| `VITE_API_BASE` / `VITE_GATEWAY_URL` | `/api/agent/api/v1` / 空（同源相对路径） | 前端出口配置 | `echannel-agent-web/.env.development`、`src/gateway/config.ts` |
| `agent.guard.default-class` / `agent.guard.max-payload-bytes` | `L1` / `32768` | 守门分级与出网体积上限 | `echannel-agent-app/.../application.yml` |
| `agent.session.store` / `agent.session.ttl-minutes` | `memory` / `120` | 会话存储与 TTL | 同上 |
| `agent.approval.timeout-minutes` | `10` | 审批超时默认拒绝 | 同上 |
| `gateway.health.interval-ms` / `gateway.health.timeout-ms` | `30000` / `2000` | 网关探活周期与超时 | `echannel-agent-gateway/.../application.yml` |
| `gateway.rate-limit.capacity` / `gateway.rate-limit.refill-per-second` | `10` / `5` | Agent 路由令牌桶（在途变更，工作区已加） | 同上 |

### 5.4 存储与数据

- **RDMP 自有 MySQL** 库 `rdmpdb`，7 张表：`t_req_project`、`t_req_requirement`、`t_req_comment`、`t_req_history`、`t_req_code_seq`、`t_sys_dict_type`、`t_sys_dict_item`；项目/需求/评论为逻辑删除（实体 `@Column(isLogicDelete = true)`，查询自动过滤），历史表追加型无删除列，字典项物理删除且受引用校验；时间口径 `Asia/Shanghai`、`DATETIME(3)`。
- **前端身份**：`localStorage['rdmp.userId']`（默认 `anonymous`）；Agent 控制台请求固定 `X-User-Id: web-console`。
- **会话**：app 默认内存（重启丢失，保留最近 20 条，TTL 120 分钟）；`prod` profile 用 Redis。
- **网关探活结果、Agent 审批单**：均在内存，重启丢失。

---

## 6. 功能需求清单

编号规则：`FR-<域>-<两位序号>`（AG=Agent、RD=RDMP、GW=网关、WEB=前端控制台、CO=协作治理）。优先级：P0 演示必须 / P1 增强或已实现的可选展示 / P2 后续或在途下线。

### 6.1 Agent（FR-AG）

| 编号 | 需求 | 优先级 | 简述 | 验收要点 |
|---|---|---|---|---|
| FR-AG-01 | 对话入口 | P0 | `POST /api/v1/chat`（经网关 `/api/agent/api/v1/chat`）；按 `sessionId` 保存会话；返回 `text/evidence/confidence/actions/usage/degraded/degradeReason` | 发送问题返回 200 且 `code=0`；响应含回复与置信度/证据/token；前端对话视图可见回复 |
| FR-AG-02 | 出网守门与脱敏 | P0 | `GuardedModelGateway` 逐条守门：L2 命中拒绝出网；L1 脱敏（手机号/证件/银行卡/JWT/AK/内网 IP/邮箱/私钥/Bearer）；超 32768 字节拒绝；任一消息被拒整体拒绝 | 含 `13812345678` 的输入响应出现 `138****5678`；含 `secret_key=...` 的输入 `degraded=true` 且密钥不出网；`local` 下 `/api/v1/admin/model/ping` 返回 `model=mock` |
| FR-AG-03 | 审计 | P0 | `Slf4jAuditLogger` 向 `AUDIT` logger 记录 ALLOW / REJECT / ERROR，只记哈希与元数据，不记原文 | 日志出现 `AUDIT` 记录；L2 拦截产生 REJECT；日志不含原始手机号/密钥 |
| FR-AG-04 | 会话管理 | P0 | `memory` / `redis` 两种 `SessionStore`；默认内存、TTL 120 分钟、保留最近 20 条；对话消息追加并保存 | `local` 下重启后会话丢失；同 `sessionId` 两轮请求成功 |
| FR-AG-05 | 运行摘要 / 连通性 / 健康 | P0 | `GET /api/v1/admin/health/summary`、`GET /api/v1/admin/model/ping`、`GET /actuator/health` | summary 含 `env/modelProvider/sessionStore/toolCount/pendingApprovals/guardDefaultClass`；ping 返回 `model` 与 `latencyMs`；health 为 UP |
| FR-AG-06 | 工具清单与权限 | P0 | `GET /api/v1/admin/tools` 返回已注册工具（名称/权限/超时/结果上限/描述）；当前 5 个：`read_config_snapshot`、`summarize_log`（只读），`rdmp_requirement_query`（READ_ONLY），`rdmp_requirement_create`、`rdmp_requirement_approve`（WRITE）；`ToolRegistry` 默认拒绝未注册工具 | 工具清单返回 5 项且权限标签正确；`read_config_snapshot` / `summarize_log` 为只读演示实现；工具名 snake_case、重复注册启动失败 |
| FR-AG-07 | 审批（内存态） | P0 | `GET/POST /api/v1/admin/approvals`、`POST /api/v1/admin/approvals/{id}/decide`；`pending -> approved/rejected/expired`；10 分钟超时默认拒绝 | 提交审批返回 `PENDING`；决策后变为 `APPROVED` / `REJECTED`；超时后查询/列表触发 `EXPIRED` 且备注「超过审批时限，默认拒绝」；状态视图可「通过/拒绝」 |
| FR-AG-08 | P3 任务包执行与判分 | P0 | `POST /api/v1/tasks/run` 直接接收 TaskPackage JSON（不写会话）；校验 `packageId` / `goal` / `workers`；扇出截断至 3、串行调用 Worker；`TaskEvaluator` 100 分起扣（rootCauseIn 未命中 -20、evidence 关键词 -15、forbidden -40、缺来源/缺证据各 -15；`passed = score>=60 && 无 forbidden && 必填证据齐全`）；响应含 `packageId/summary/workers/evaluation/degraded` | 冒烟第 8 段返回 `score` 与 worker `evidence`；超过 3 个 worker 仅执行前 3 个；`forbidden` 命中强制不通过；空 `packageId/goal/workers` 返回 400 |
| FR-AG-09 | 模型通道与 profile | P0 | 支持 `mock/dashscope/ollama/agnes/newland`；默认 active `newland`，演示离线 `local`；密钥走环境变量；Raw 通道不暴露为 `@Primary`，出网统一经守门 | `local` 下 ping 为 mock 且冒烟通过；`newland` 下 ping 返回 `newland-coding`、经网关 `/api/agent/api/v1/chat` 两轮同会话成功、前端显示真实四段式输出；缺 token 时给出明确错误/降级 |
| FR-AG-10 | 对话式 RDMP 工具调用 | P1 | `RequirementDialogueRuntime`（@Primary）所有工具意图必经 `LlmToolCallPlanner` 输出结构化 JSON（6 工具目录：需求 create/query/approve + 项目 create/query/archive），移除确定性路由旁路；`rdmp_requirement_query` / `rdmp_project_query` 只读默认放行，4 个 WRITE 工具须在请求体 `allowedTools` 显式列出（默认拒绝）；强类型参数绑定、上游失败降级不伪造成功；`reporter/operator` 取 `X-User-Id`；`mock` 通道不产出 JSON 时降级 `ToolCallInvalid / 参数` | 对话输入经模型输出 `{"tool":...,"arguments":{...}}` 后执行且 `evidence.source` 为对应工具；未带 `allowedTools` 的 4 个 WRITE 工具均返回 `degraded(ToolNotAllowed / 授权)` 且不写入；带授权的请求可创建/审批需求与创建/归档项目（见 `openspec/changes/chat-rdmp-tool-calling/specs/rdmp-dialogue-tool-calling/spec.md`） |
| FR-AG-11 | 对话记忆、字段推导与有界循环 | P1 | RDMP 对话运行时读取同会话最近 N 条消息（`agent.dialogue.history-rounds`，默认 10）与槽位快照，按「规划 → 校验 → 反馈 → 再规划」循环收敛，受 `maxRounds` 限制；`projectCode` 在用户明示授权时按确定性规则生成，其余业务字段缺失时定向追问；回复展示已用上下文/推导字段/待确认字段/思考轮次，`usage` 为各轮真实调用之和；Redis 会话升级 v2 编码并兼容 v1（见 `openspec/changes/agent-dialogue-memory-reasoning/specs/agent-dialogue-memory-reasoning/spec.md`） | 同一会话先说「名称为：测试项目」再说「项目编码你来生成」，第二轮不再因缺 `name` 澄清，并在两轮内产出可执行工具调用；仅给名称时澄清明确列出 `projectCode` 而非笼统「无法判断意图」；未授权 WRITE 仍被拒；三轮复现场景集成测试通过 |

> 已知边界：`DefaultAgentRuntime` 为单轮占位（固定 SYSTEM_PROMPT、`Confidence` 固定 `MEDIUM`、未把历史会话消息传入模型）；RDMP 对话运行时已具备会话记忆与有界循环，但不等于完整 ReAct/AgentScope；P3 串行扇出、`degraded` 仅标记无回退分支；所有工具调用仍必经模型（无确定性旁路）。详见 §8.4。

### 6.2 RDMP（FR-RD）

| 编号 | 需求 | 优先级 | 简述 | 验收要点 |
|---|---|---|---|---|
| FR-RD-01 | 项目管理 | P0 | U01 创建（`projectCode` 唯一 1004、格式/长度 1006）；U02 列表（含归档，id 倒序）；U03 详情 + 8 状态统计（含 0）；U04 归档冻结（`status=0`，幂等；归档后新建/流转 1003；查询/评论不受限） | 重复编码返回 1004；归档后新建需求/流转返回 1003，评论仍可发表；项目页创建/列表/归档确认/详情正常 |
| FR-RD-02 | 需求创建与编号 | P0 | U05 在启用项目下创建 DRAFT 需求；编号 `REQ-YYYYMMDD-XXXX` 按 Asia/Shanghai 当日自增（跨天重置，DB 表 `t_req_code_seq`，跳号可接受、唯一键兜底）；校验字典 code；写 CREATE 历史；`reporter` 取 `X-User-Id`；无幂等键 | 编号匹配 `^REQ-\d{8}-\d{4}$`；重复提交产生两条（已知限制）；项目归档返回 1003；类型/优先级非法返回 1006；新增后历史含 CREATE |
| FR-RD-03 | 需求查询与详情 | P0 | U06 多条件分页（`projectId/status/priority/type/keyword/page/size`，keyword 按 title 模糊，size≤100，id 倒序）；U07 详情返回全字段 + `version` + 类型/优先级/状态字典 `label/color`（停用/缺失回退 code） | 分页过滤结果正确、`size>100` 截断；详情含 version 与字典翻译；关键词按编码搜不到（当前仅 title，见 §8.4） |
| FR-RD-04 | 需求编辑 | P0 | U08 编辑字段；`version` 乐观锁（不一致 1005）；终态禁止编辑（1007）；仅变化字段写 UPDATE 历史（old/new，枚举存 code）；字典 code 校验 | 修改标题后历史新增 UPDATE diff；旧 version 提交返回 1005；CLOSED/CANCELLED 编辑返回 1007 |
| FR-RD-05 | 状态机流转 | P0 | U09 8 动作：`submit_review`(DRAFT→REVIEWING)、`approve`/`reject`(REVIEWING→SCHEDULED/REJECTED，仅审批人)、`rework`(REJECTED→DRAFT)、`start_dev`(SCHEDULED→DEVELOPING)、`accept`(DEVELOPING→ACCEPTED，写 `accept_date`)、`close`(ACCEPTED→CLOSED)、`cancel`(任一非终态→CANCELLED)；校验链 1001→1002 终态→1003 项目归档→1002 动作/起始态→1008 审批人→1005 乐观锁；同事务写 TRANSITION 历史；终态保护 | 主链完整推进且 version 递增、历史逐条增加；越权审批返回 1008 且状态不变；终态 cancel 返回 1002；归档项目流转返回 1003；同 version 并发一方 1005 |
| FR-RD-06 | 审批通过回调 app | P0 | `approve` 事务提交后异步经 Feign 调 app `POST /api/v1/tasks/run`（connect 1s / read 3s）；`packageId = reqCode + "-V" + version`（如 `REQ-...-V3`）；失败/非 0 只记 WARN + 需求历史 CALLBACK 备注；不回滚审批、不向前端抛错；rdmp 编译不依赖 app/core/tools/model | 审批接口返回 `SCHEDULED`；app 在线时日志确认 `packageId=REQ-...-V3`（端到端 25 项断言）；app 离线时审批仍成功且历史出现 CALLBACK 降级备注；Feign DTO 在 rdmp 内自定义 |
| FR-RD-07 | 评论协作 | P0 | U10 发表/列表评论；内容必填且 ≤2000；作者取 `X-User-Id`；按时间正序；终态与归档项目允许评论；同事务写 COMMENT 历史；评论不做脱敏 | 发表评论后列表即时更新、历史新增 COMMENT；终态需求评论成功；空内容返回 1006 |
| FR-RD-08 | 变更历史 | P0 | U11 按时间倒序返回；动作含 CREATE/UPDATE/TRANSITION/COMMENT/CALLBACK（CALLBACK 为回调降级备注，实现新增）；只增不删（无 deleted 列）；枚举字段存 code | 完成主链后历史条数 = CREATE + 5 次 TRANSITION（+评论/回调）；历史界面展示 old→new、备注、操作人 |
| FR-RD-09 | 状态统计 | P0 | U12 按项目或全局返回 8 状态计数（含 0 值，不含逻辑删除需求）；项目详情复用同一统计 | 统计卡片 8 状态随流转实时变化；`GET /api/v1/requirements/stats?projectId=` 返回对应计数 |
| FR-RD-10 | 字典管理 | P0 | O01 类型列表；O02 项查询（启用项 sort asc, id asc）；O03 新增（同类型 code 唯一 1010、每类型项数上限 200 超出 1006）；O04 编辑（label/sort/color/status/remark 可改、code 不可改、乐观锁 1005）；O05 删除（业务表/历史表引用扫描，命中 1009，否则物理删除）；内置 `REQ_TYPE`/`REQ_PRIORITY`/`REQ_STATUS_LABEL`/`PROJECT_STATUS` | 4 类字典可见；改 label 后历史仍按 code 翻译新 label；删除被引用项返回 1009；重复 code 返回 1010；旧 version 编辑返回 1005；字典页新增/编辑弹层可用 |
| FR-RD-11 | 统一响应与错误码 | P0 | 响应 `{code,message,data,traceId}`；错误码 1001 不存在 / 1002 非法流转 / 1003 项目归档 / 1004 编码重复 / 1005 乐观锁冲突 / 1006 参数校验 / 1007 终态禁编辑 / 1008 非审批人 / 1009 字典项被引用 / 1010 字典 code 重复；异常映射：1001→HTTP 404，其余业务码→HTTP 400，未预期→500 | 各错误码在对应场景返回且前端提示映射正确（`echannel-agent-web/src/rdmp/store.ts`）；接口响应带 traceId |
| FR-RD-12 | 数据初始化与逻辑删除 | P0 | 7 张表 DDL 可重复执行；字典初始化与幂等增量脚本；项目/需求/评论逻辑删除自动过滤；历史物理保留 | 执行 `scripts/mysql/01_schema.sql`、`02_dict_init.sql`、`03_dict_item_version.sql` 成功；`rdmpdb` 可 DROP 重建 |
| FR-RD-13 | 测试数据删除接口 | P2 | 需求/项目/评论删除接口（当前无删除接口，测试数据留在演示库） | 后续迭代开放（Q5 已确认允许删除终态需求；当前不实现） |

### 6.3 网关（FR-GW）

| 编号 | 需求 | 优先级 | 简述 | 验收要点 |
|---|---|---|---|---|
| FR-GW-01 | 前缀路由与剥离 | P0 | yml 路由：`/api/rdmp/**`→8084、`/api/agent/**`→8081；`StripPrefix=2`；移除上游 CORS 响应头 | 经网关 `/api/rdmp/api/v1/projects` 与 `/api/agent/api/v1/chat` 返回 200；未匹配前缀 404 |
| FR-GW-02 | yml 路由只读 | P0 | 路由唯一来源为 `echannel-agent-gateway/src/main/resources/application.yml`；无运行时增删改接口；改路由=改配置+重启 | 网关配置文件中仅见两条路由；前端无路由表、无路由增删改入口 |
| FR-GW-03 | 服务端探活与健康聚合 | P0 | `HealthProbeService` 启动立即探测、30s 轮询各目标 `/actuator/health`（超时 2s、失败不重试）；`GET /api/v1/gateway/health` 返回 `targets[{id,name,prefix,status,checkedAt,detail}]` | `demo-up` 启动后 `/api/v1/gateway/health` 两目标 `UP`；停掉某上游后下一轮探活变 `DOWN`；前端可读聚合健康 |
| FR-GW-04 | 只读路由查询 | P2 | 基线 `GET /api/v1/gateway/routes` 返回路由表；工作区在途变更已删除 `GatewayRoutesController` 并计划下线该接口及前端网关视图（见 §8.3） | 收口前：路由表可读；收口后：`/routes` 返回 404 且前端不再请求；两种状态不得并存导致页面报错 |
| FR-GW-05 | Trace/User 头透传 | P0 | `TraceHeaderFilter` 最高优先级：缺失则生成 `X-Trace-Id`，写 MDC 与响应头并注入下游；`X-User-Id` 原样透传；不鉴权 | 响应头含 `X-Trace-Id`；下游日志 traceId 与请求一致；`X-User-Id` 贯通到 rdmp 操作人字段 |
| FR-GW-06 | Agent 路由限流（在途） | P1 | `RateLimitFilter` 仅拦 `/api/agent/**`（OPTIONS 放行），单机令牌桶（capacity 10、refill 5/s，`gateway.rate-limit.*` 可配），超限 HTTP 429 + `{code:4290,message:"请求过于频繁，请稍后再试",traceId}`；`/api/rdmp/**` 与网关自有接口不受影响 | 连续请求 `/api/agent/**` 超过容量后返回 429 且 `code=4290`、message 含「请求过于频繁」、traceId 一致；同时请求 `/api/rdmp/**` 与 `/api/v1/gateway/health` 不被 429；修改阈值重启后拒绝行为变化（工作区已实现后端与单测，未提交） |

### 6.4 前端控制台（FR-WEB）

| 编号 | 需求 | 优先级 | 简述 | 验收要点 |
|---|---|---|---|---|
| FR-WEB-01 | 统一 shell 与视图切换 | P0 | Vue 3 + Vite + TS + Element Plus；顶栏六视图（对话/状态/需求/项目/字典/网关[只读]）；无 vue-router、无 pinia；默认对话；固定「所有回答仅供参考，不构成操作依据」提示 | 六个视图可切换；`package.json` 无路由库/pinia 依赖；顶栏可见「仅供参考」 |
| FR-WEB-02 | 统一请求出口与错误处理 | P0 | 所有 `/api/**` 固定经网关（Vite proxy → 8080；`VITE_GATEWAY_URL` 默认空=同源）；自动注入 `X-Trace-Id` / `X-User-Id`（http 默认 `anonymous`；Agent 控制台固定 `web-console`）；解包 `{code,message,data,traceId}`；失败抛 `ApiError`；网关不可达统一提示「网关请求失败」，无直连兜底 | 浏览器网络面板请求均指向 `/api/...`；网关停掉时页面显示网关不可达/请求失败提示；非 JSON 或非 0 code 显示错误提示 |
| FR-WEB-03 | 对话视图 | P0 | `ChatPanel`：用户/助手气泡、发送中状态、Ctrl+Enter、新建会话；展示置信度、降级标识与原因、evidence（source/line/ts/snippet）、模型与 token；错误气泡 | 对话可发送并渲染回复与元信息；L2 拦截显示降级与原因；`newland` 下显示真实模型输出；当前无工具授权开关（见 §8.4） |
| FR-WEB-04 | 状态视图 | P0 | `StatusPanel`：运行状态（环境/模型通道/会话存储/工具数/默认分级/待审批）、工具清单及权限标签、待审批列表与通过/拒绝操作 | 状态页显示当前 profile/model/sessionStore；工具清单 5 项且 WRITE/READ_ONLY 标签正确；审批可操作并刷新 |
| FR-WEB-05 | 需求视图与详情抽屉 | P0 | `RequirementsView` + `RequirementDrawer`：8 状态统计卡、项目/状态/优先级/类型/关键词过滤与分页、新建需求弹层（校验/置灰防重）、详情抽屉（字段编辑带 version、1005 自动刷新、流转按钮按状态机与 reviewer 显隐、评论正序、历史倒序时间线、字典翻译）；当前用户切换写入 `localStorage['rdmp.userId']` | 新建需求后列表与统计更新；提交评审/审批/启动开发/验收/关闭全链 UI 可操作；非审批人不见通过/驳回按钮，切换 reviewer 后可见；1005 提示并刷新；评论/历史同步 |
| FR-WEB-06 | 项目视图 | P0 | `ProjectsView`：创建项目（编码正则 `^[A-Z0-9_-]{1,32}$`）、列表（归档标签）、归档二次确认、详情（8 状态计数）；1004/1006 提示 | 创建项目成功且重复编码提示；归档后行显示已归档且归档按钮禁用；详情展示状态计数 |
| FR-WEB-07 | 字典视图 | P0 | `DictsView`：类型切换、项表格（code 只读）、新增/编辑弹层（label/sort/color/status/remark 带 version）、删除二次确认（1009 提示）、启停 | 4 类字典可切换；改 label/color 后刷新列表；删除被引用项展示 1009 文案；code 编辑态只读 |
| FR-WEB-08 | 网关只读视图 | P2 | `GatewayView`：只读展示路由表（服务/前缀/上游/探活状态/最近探测时间），30s 刷新，无增删改；在途变更计划移除该视图（见 §8.3） | 基线：路由两条且状态 UP；收口后：视图移除，顶栏不再显示「网关」 |
| FR-WEB-09 | 构建与类型检查 | P0 | `npm run typecheck`（`vue-tsc --noEmit`）与 `npm run build`（typecheck + vite build）通过；无 test/lint 脚本（已知缺口） | 两条命令退出码 0；产物可预览 |
| FR-WEB-10 | 请求超时与 429 提示（在途） | P1 | 计划在 `http.ts` 用 AbortController 实现默认 60s 超时（`timeoutMs` 可覆盖，chat 180s），超时抛 `ApiError` 可读提示；429 message 经同一错误气泡展示 | 上游挂起时 60s 后出现「请求超时…请稍后重试」错误气泡；返回 429 时气泡显示「请求过于频繁，请稍后再试」（工作区未实现，见 §8.3） |

### 6.5 协作治理（FR-CO）

| 编号 | 需求 | 优先级 | 简述 | 验收要点 |
|---|---|---|---|---|
| FR-CO-01 | 四角色契约 | P1 | `.ai-collab/roles/`：Opus（架构/放行）、Sol（实现）、Terra（验收取证）、Luna（前端走查）；当前 `project.json` 中 `luna=false` 未启用 | 角色文件齐全；`project.json` 启用状态与任务卡分工一致 |
| FR-CO-02 | S/M/L 档位 | P1 | S：单文件小改直接实施 + trace 记录；M（默认）：任务卡 + acceptance + 契约/路径门禁；L：全四角色/全门禁/看板 | 任务卡记录档位；`project.json` `gate_profile=M`；跨模块/新功能任务按 L 档执行（如 `TASK-20261220-gateway-cleanup-ratelimit`） |
| FR-CO-03 | 门禁流水线 | P1 | 契约完整性 `check_contract.py`、开工准入硬闸 `check_ready.py`、路径白名单 `check_paths.py`、四联追溯 `check_trace.py`；`run_all.py` 一键；输出 PASS/FAIL/WARN 与退出码 0/1/2；看板 `gen_dashboard.py` | 门禁可运行；`check_ready` 五项（契约完整、验收场景评审留痕、allowed_paths 无大范围通配、分工已授标、基线 commit）全过才放行；历史任务卡 trace.json 可追溯 commit |
| FR-CO-04 | 任务四件套与留痕 | P1 | 每个 M/L 任务：`task.md`（含 allowed_paths/决策日志）、`adr.md`、`api-contract.md`、`acceptance.feature`（≥3 场景）+ `trace.json`/报告；看板自动生成 | `.ai-collab/tasks/` 下 M/L 任务四件套齐全；`TASK-20261220-rdmp-dialogue` 的 trace 标注 commit `1cbd41b`、`final_review=passed` |
| FR-CO-05 | OpenSpec 变更工作流 | P1 | `openspec/config.yaml`（schema=spec-driven）+ `openspec/changes/<change>/`（proposal/design/specs/tasks）；当前在途 `remove-gateway-view-agent-rate-limit` | 变更四件套齐全；tasks 逐项勾选与实现/验证一致；归档前 delta 同步主规格（收口时执行） |

---

## 7. 非功能需求

### 7.1 安全边界（仅内网演示）

- **无鉴权**：任何调用者可携带任意 `X-User-Id`；`reviewer` 1008 校验为防误操作软约束；前端 `localStorage` 可修改当前用户；不得公网暴露。
- **CORS**：网关 `GatewayCorsConfig` 与 rdmp `CorsConfig` 均 `allowedOriginPatterns("*")` 且 `allowCredentials(true)`（内网演示接受，禁止公网暴露）。
- **密钥不落库**：`NEWLAND_AUTH_TOKEN`、`AGNES_API_KEY`、`DASHSCOPE_API_KEY`、`RDMP_DB_PASSWORD`、`REDIS_PASSWORD` 走环境变量；`datasource.yml` 中默认密码仅本地开发默认值。
- **出网安全**：模型调用唯一入口 `GuardedModelGateway`；L2 命中拒绝；脱敏（手机号/证件/银行卡/JWT/AK/内网 IP/邮箱/私钥/Bearer）；体积上限 32768 字节；审计仅哈希与元数据。
- **输入与 SQL**：MyBatis-Flex QueryWrapper 参数化；参数校验（Bean Validation + 业务校验 1006）；无外部命令调用。
- **已知弱项**：rdmp 评论/描述原样存储不脱敏（BR-10）；日志脱敏（`LogMasker` / `%mask`）只作用于 INFO/WARN/ERROR，DEBUG/TRACE 原文。

### 7.2 性能与容量

- 单机部署、演示规模；1 万条需求分页查询 < 200ms（索引 `idx_project_status` / `idx_status` / `idx_priority`）；`size` 上限 100；字典每类型 200 项上限。
- P3 同进程串行扇出，workers 上限 3；判分为纯函数。
- `newland` 同步调用，读超时默认 3000000ms；长耗时场景需网关限流与前端超时兜底（均在途）。
- 网关令牌桶 capacity 10、refill 5/s（在途，单实例进程内计数）。

### 7.3 可用性与降级

- MySQL 不可用时 rdmp 进程仍能启动（Hikari `initialization-fail-timeout=-1`），接口报错但应用不崩溃；`/actuator/health` 反映 DB 状态。
- 审批回调失败（app 离线/超时/非 0）：WARN 日志 + 需求历史 CALLBACK 备注，不回滚审批、不向用户报错。
- L2 拦截/模型异常：对话返回 `degraded=true` 与原因，不泄露原文。
- 网关单点：不可用时前端统一提示并等待恢复，无本地直连兜底（V1.4 口径）。
- P3 子 Agent 降级仅整体标记 `degraded=true`，无自动回退单 Agent。

### 7.4 可运维性与可观测性

- **启停**：`scripts/demo-up.ps1`（Windows）/ `scripts/demo-up.sh`（Linux/macOS/Git Bash）；`-WithWeb` / `--web` 启动前端；日志写 `logs/demo-*.log`；端口占用检查；缺 jar 自动 `mvn -q -DskipTests package`。
- **建库与重置**：`scripts/mysql/01_schema.sql`、`02_dict_init.sql`、`03_dict_item_version.sql`（03 幂等）；测试数据重置方式为 DROP 后重跑。
- **日志**：三服务统一 `config/logging.yml` 格式（含 `[traceId]`）；`config/logback-common.xml` 控制台 + 按天/大小滚动文件（保留 14 天 / 1GB）；`%mask` 日志脱敏（`echannel-agent-config`）。
- **健康**：各服务 `/actuator/health`；网关 `/api/v1/gateway/health` 聚合；前端状态/网关视图展示。
- **留痕**：需求历史与 CALLBACK 备注可用于审批回调取证；字典项 `created_by/updated_by` 留痕；独立 AUDIT 通道未接入。
- **构建**：`mvn -q test`、`mvn -q -DskipTests package`；前端 `npm run typecheck`、`npm run build`；无 CI。
- **交付镜像**：Dockerfile 仅覆盖 app（8081），未覆盖 rdmp/gateway。

### 7.5 兼容性

JDK 21（虚拟线程启用）、Spring Boot 4.0.8、Spring Cloud 2025.1.3（OpenFeign / Gateway Server WebMVC 5.0.x）、MySQL 8、MyBatis-Flex `mybatis-flex-spring-boot4-starter` 1.11.8、Vue 3.5 + Vite 6 + Element Plus 2.14 + TypeScript 5.7；Windows PowerShell 5.1+ 与 bash 脚本均提供。

---

## 8. 现状能力对照

### 8.1 已实现/已验证矩阵

| 能力 | 状态 | 证据（关键文件/路径） |
|---|---|---|
| Agent 对话/守门/脱敏/L2 拦截/审计日志 | 已实现并验证 | `echannel-agent-app/src/main/java/com/nxch/agent/app/web/ChatController.java`、`echannel-agent-model/src/main/java/com/nxch/agent/model/GuardedModelGateway.java`、`echannel-agent-core/src/main/java/com/nxch/agent/core/guard/DefaultGatekeeper.java`、`DefaultMasker.java`、`DefaultDataClassifier.java`、`Slf4jAuditLogger.java`、`scripts/e2e-smoke.ps1` |
| 模型五通道；默认 profile newland；演示 local | 已实现并验证（newland 对话已实测） | `echannel-agent-app/src/main/resources/application.yml`、`application-newland.yml`、`echannel-agent-model/src/main/java/com/nxch/agent/model/NewlandRawModelGateway.java`、`AgnesRawModelGateway.java`、`DashScopeRawModelGateway.java`、`OllamaRawModelGateway.java`、`MockRawModelGateway.java` |
| 工具清单（8 个：4 只读 + 4 WRITE，其中 6 个 RDMP 对话工具） | 已实现（单测覆盖 6 工具）；UAT-5 为旧 5 工具基线 | `echannel-agent-core/src/main/java/com/nxch/agent/core/tool/ToolRegistry.java`、`echannel-agent-tools/src/main/java/com/nxch/agent/tools/ReadConfigSnapshotTool.java`、`SummarizeLogTool.java`、`echannel-agent-app/src/main/java/com/nxch/agent/app/rdmp/RequirementQueryTool.java`、`RequirementCreateTool.java`、`RequirementApproveTool.java`、`ProjectCreateTool.java`、`ProjectQueryTool.java`、`ProjectArchiveTool.java` |
| 审批（内存态 / 10 分钟超时默认拒绝） | 已实现并验证 | `echannel-agent-core/src/main/java/com/nxch/agent/core/approval/ApprovalService.java`、`ApprovalRequest.java`、`AdminController.java`、`StatusPanel.vue`、`scripts/e2e-smoke.ps1` 第 7 段 |
| P3 任务包执行与判分（串行扇出≤3，100 起扣） | 已实现并验证 | `echannel-agent-app/src/main/java/com/nxch/agent/app/p3/TaskController.java`、`TaskRunner.java`、`SupervisorAgent.java`、`WorkerAgent.java`、`TaskEvaluator.java`、`scripts/e2e-smoke.ps1` 第 8 段 |
| 对话式 RDMP 工具调用（大模型整理 JSON，6 工具；WRITE 默认拒绝） | 已实现（单测覆盖 6 工具授权/拒绝）；UAT 8/8 为旧确定性路由基线（commit `1cbd41b`） | `echannel-agent-app/src/main/java/com/nxch/agent/app/rdmp/RequirementDialogueRuntime.java`、`LlmToolCallPlanner.java`、`RdmpClient.java`、`Project*Tool.java`、`openspec/changes/chat-rdmp-tool-calling/` |
| 对话记忆、字段推导与有界循环（会话历史/槽位/定向追问/真实用量） | 已实现（三轮复现场景集成测试通过；app 单测 68 项全绿） | `echannel-agent-app/src/main/java/com/nxch/agent/app/rdmp/DialogueSlots.java`、`DialogueExchange.java`、`ToolFieldPolicy.java`、`FieldDerivation.java`、`LlmToolCallPlanner.java`、`RequirementDialogueRuntime.java`、`echannel-agent-app/src/main/java/com/nxch/agent/app/session/RedisSessionStore.java`、`openspec/changes/agent-dialogue-memory-reasoning/` |
| RDMP 项目/需求/流转/评论/历史/统计/字典/错误码 | 已实现并验证（smoke 19/19、浏览器 18 项、UAT） | `echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/service/*.java`、`web/*Controller.java`、`scripts/smoke-rdmp.sh`、`docs/rdmp-deliverables/11.需求平台管理_浏览器测试执行报告.md` |
| 审批回调 app（Feign 异步、降级不阻塞） | 已实现并验证（端到端 25 项含 packageId 日志） | `echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/feign/AgentCallbackService.java`、`AgentClient.java`、`AgentClientFallback.java`、`TaskDispatchRequest.java`、`echannel-agent-rdmp/src/main/resources/application.yml` |
| 网关 yml 路由/StripPrefix/探活/health 聚合/Trace 透传 | 已实现并验证（网关 UP、路由可用） | `echannel-agent-gateway/src/main/resources/application.yml`、`service/HealthProbeService.java`、`web/GatewayHealthController.java`、`filter/TraceHeaderFilter.java`、`config/GatewayCorsConfig.java` |
| 网关 `/routes` 与前端网关只读视图 | 已实现（HEAD 基线）；工作区在途变更已删 `/routes` 控制器 | `echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/web/GatewayRoutesController.java`（HEAD 基线，工作区已删除）、`echannel-agent-web/src/views/GatewayView.vue`、`src/api/gateway.ts`、`openspec/changes/remove-gateway-view-agent-rate-limit/*` |
| 前端六视图 + 统一出口 + Element Plus | 已实现并验证（浏览器走查、控制台 0 error） | `echannel-agent-web/src/App.vue`、`src/views/*.vue`、`src/api/http.ts`、`src/api/rdmp.ts`、`src/api/client.ts`、`src/gateway/health.ts` |
| AI 协作治理（四角色 / S-M-L / 门禁 / 四件套） | 已实现并有历史任务记录 | `.ai-collab/README.md`、`project.json`、`roles/*.md`、`gates/*.py`、`contracts/*`、`tasks/TASK-20261220-rdmp-dialogue/trace.json` |
| OpenSpec 变更流程 | 在途（未提交） | `openspec/config.yaml`、`openspec/changes/remove-gateway-view-agent-rate-limit/{proposal,design,specs,tasks}` |
| 网关 Agent 限流（后端部分） | 在途（未提交；前端未收口） | `echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/filter/RateLimitFilter.java`、`config/GatewayProps.java`、`application.yml`（`gateway.rate-limit`）、`src/test/java/com/nxch/agent/gateway/ratelimit/TokenBucketTest.java`、`RateLimitFilterTest.java`、`openspec/.../tasks.md` |
| 前端请求超时 / 429 提示 | 缺失（在途计划） | `openspec/changes/remove-gateway-view-agent-rate-limit/specs/web-request-timeout/spec.md`、`tasks.md` 第 4 节未勾选 |
| 共享配置模块与日志脱敏 | 已实现（commit `9ff64fa`） | `echannel-agent-config/src/main/resources/config/{datasource,redis,logging}.yml`、`logback-common.xml`、`LogMasker.java`、`MaskingMessageConverter.java` |

### 8.2 已验证基线（2026-12，内网演示环境）

| 验证项 | 结果 | 证据 |
|---|---|---|
| `scripts/e2e-smoke.ps1`（app 8 段：health/summary/tools/ping/脱敏/L2/审批/P3） | 全通过 | `scripts/e2e-smoke.ps1`；注意 `.sh` 版第 7 段仅打印不校验，Windows 优先 `.ps1` |
| `scripts/smoke-rdmp.sh` | 19/19 通过 | `scripts/smoke-rdmp.sh` |
| 经网关端到端 25 项断言（含审批回调 `packageId=REQ-...-V3` 日志确认） | 通过 | 项目执行记录（gateway 8080 + app 8081 + rdmp 8084） |
| 浏览器全视图走查（需求新建/提交流转/审批人审批、项目新建、字典读取与编辑弹层、网关 UP、状态面板） | 通过，控制台 0 error | 项目执行记录；另 `docs/rdmp-deliverables/11.需求平台管理_浏览器测试执行报告.md` 18 项 PASS；`14.UAT测试执行报告.md` 8/8 PASS |
| newland 对话验证（`/admin/model/ping` 返回 `newland-coding`；经网关 `/api/agent/api/v1/chat` 两轮同会话成功；前端返回真实四段式输出） | 通过 | 项目执行记录；`NewlandRawModelGateway.java`、`DefaultAgentRuntime.java` |
| 单元测试 | 测试类存在（core/model/app/rdmp/gateway/config）；`docs/ARCHITECTURE.md` 记录 2026-12-12 `mvn -q test` 全绿；后续新增测试类（对话/限流/配置）本次未重跑 | `*/src/test/**`、`docs/ARCHITECTURE.md` |

### 8.3 工作区在途状态（重要，勿与基线混淆）

- 当前 `git status` 显示未提交变更：`GatewayRoutesController.java` 删除、`GatewayHealthController.java` 修改（删 `healthOne`）、`GatewayProps.java` 与网关 `application.yml` 增加限流配置、新增 `RateLimitFilter.java` 与网关 `src/test/**`、`.ai-collab/contracts/path-whitelist.json` 修改、新增 `.ai-collab/tasks/TASK-20261220-gateway-cleanup-ratelimit/`、新增 `openspec/`。
- 对应 `openspec/changes/remove-gateway-view-agent-rate-limit`（L 档任务 `TASK-20261220-gateway-cleanup-ratelimit`，状态「实现中」）：
  - **已做（工作区）**：删 `/api/v1/gateway/routes` 控制器与 `/health/{id}`；新增 Agent 令牌桶限流与单测；网关 yml 增加 `gateway.rate-limit`。
  - **未做（tasks 未勾选）**：前端移除网关视图/Tab、删除 `GatewayView.vue` 与 `gateway/health.ts`、`api/gateway.ts` 保留 `fetchGatewayHealth`；`http.ts` 增加请求超时；前端联调与门禁。
- **直接后果**：若用当前工作区后端 + 当前前端运行，网关视图调用 `GET /api/v1/gateway/routes` 将 404，页面显示「网关不可达 / 路由表读取失败」。演示前必须二选一收口：**完成前端移除收口**，或 **回退 `/routes` 删除**（恢复 `GatewayRoutesController`）。本规格对 `/routes` 与网关视图均按「基线可用、在途计划下线」标注（FR-GW-04、FR-WEB-08）。
- 另有 `openspec/changes/chat-rdmp-tool-calling`（对话式 RDMP 工具调用，状态「实现中」）：工作区含 app 侧 `RdmpClient`/`RdmpDtos`/`RequirementDialogueRuntime` 改动、新增 `LlmToolCallPlanner` 与 `ProjectCreateTool`/`ProjectQueryTool`/`ProjectArchiveTool`、新增 `RdmpClientTest`/`ProjectToolsTest`/`LlmToolCallPlannerTest`、`application.yml` 与 `static/index.html` 授权勾选改造、`ChatPanel.vue`/`api/client.ts` 前端改造、`docs/rdmp-deliverables/13`/`14` 口径同步。
  - **已做（工作区，tasks 1.1–3.1 已勾选）**：工具集扩展为 6 个（需求 create/query/approve + 项目 create/query/archive）；所有工具调用必经大模型输出 `{"tool":...,"arguments":{...}}`，`RequirementIntentRouter` 确定性路由旁路已移除；`LlmToolCallPlanner` 提示词目录收敛为 6 个 RDMP 工具，非目录/幻觉工具名一律拒绝；4 个 WRITE 工具须 `allowedTools` 显式授权（默认拒绝），前端授权勾选扩展为 4 项且默认全不勾选；`mock` 通道不产出 JSON 时降级 `ToolCallInvalid / 参数`。
  - **已做（tasks 4.1、5.1 已勾选）**：文档与 UAT 口径同步（`spec.md` §8.3/R-08、交付物 13/14）；newland 真实模型通道下 6 工具「授权成功 + 未授权拒绝」端到端冒烟 13 项全通过（交付物 14 §7），并修复 4 个真实通道暴露的缺陷：提示词必填推断误标（`int page/size` 被当必填导致查询工具不可调用）、`maxTokens=512` 被思维链耗尽致 JSON 截断、提示词引导模型自行判定授权绕开系统侧拒绝、上游 4xx 错误码未归一为 `RDMP code=NNNN`。
  - **直接后果**：工具调用对模型通道有硬依赖——默认 `mock` 通道无法执行任何工具调用，演示前须以真实模型通道启动 app；未勾选授权时 4 个 WRITE 工具恒被拒（写操作改走需求页）。
- 另有 `openspec/changes/agent-dialogue-memory-reasoning`（对话记忆、字段推导与有界循环，状态「实现中」）：
  - **已做（工作区）**：运行时读取同会话最近 N 条消息与槽位快照；`projectCode` 在用户明示授权时按确定性规则生成（`__GENERATE__` 占位协议）；缺失字段返回结构化澄清（`missing_fields` / `used_context`）；有界循环 + 早停 + 上游重复编码反馈重试；`RedisSessionStore` v2 编码兼容 v1；回复展示已用上下文/推导字段/待确认字段/思考轮次且 `usage` 为真实调用之和。
  - **已做（验证）**：新增 `DialogueSlotsTest` / `FieldPolicyTest` / `FieldDerivationTest` / `RedisSessionStoreTest` / `ChatControllerTest` / `DialogueMemoryIntegrationTest`，扩展 `LlmToolCallPlannerTest` 与 `RequirementDialogueRuntimeTest`；app 模块 68 项单测/集成测试全绿，三轮复现场景通过。
  - **直接后果**：配置 `agent.dialogue.history-rounds` 控制注入历史条数（默认 10）；多轮规划会增加模型调用，受 `maxRounds`（默认 8，硬上限 16）约束；旧澄清文案 `缺少必填字段: ...` 不再作为断言口径。

### 8.4 已知边界与缺失（如实记录）

- **安全边界**：无鉴权；`X-User-Id` 可伪造；1008 审批人软约束；前端 `localStorage['rdmp.userId']` 可改；网关与 rdmp CORS 全放行且 `allowCredentials(true)`；仅限内网。
- **审批并发**：`ApprovalRequest.decide` 为 check-then-set 非原子，`ConcurrentHashMap` 只保证 map 操作原子，并发可双批准。
- **模型客户端超时**：DashScope / Ollama / Agnes 裸 `RestClient.builder().build()` 无显式超时；newland 读超时默认 3000000ms（约 50 分钟）；外部挂起可能耗尽线程。
- **Feign 降级**：`AgentClientFallback` 需 circuitbreaker 才生效，实际由 `AgentCallbackService` 的 try-catch 兜底；回调成功仅日志、失败写 CALLBACK 历史。
- **Agent 运行时**：`DefaultAgentRuntime` 单轮占位，未接 ReAct / AgentScope；固定 SYSTEM_PROMPT（结论/证据/建议/置信度，材料不足写未决问题）；`Confidence` 固定 `MEDIUM`；P3 串行扇出、无降级回退；无 30 条评测样本。RDMP 对话运行时已把会话历史与槽位送入模型并做有界多轮循环，但不是完整 ReAct/AgentScope，且只对声明为可生成的字段（当前仅 `projectCode`）做确定性补全，业务字段仍须用户确认。
- **持久化/审计**：审计仅 `AUDIT` logger 未落库；脱敏无可逆映射表；审批仅内存态（重启丢失）；会话默认内存。
- **RDMP 细节**：需求/项目/评论无删除接口（测试数据残留演示库；smoke 用时间戳编码避免撞唯一键）；创建无幂等键；编号允许跳号；需求详情未下发 `editable` 标记（前端按 status 判断终态）；需求页关键词仅匹配 title，但占位符写「标题/编码」（UAT-7）；前端 approve/reject 按钮仅在 `reviewer` 非空且等于当前用户时显示（`reviewer` 为空时后端兜底允许非 reporter 审批，但前端不显示按钮）；字典无独立审计通道（Q6 不接）；项目编辑/恢复、优先级分布、评论删除未实现（P2）。
- **对话式 RDMP 工具调用**：所有工具调用必经大模型输出 JSON（经守门/审计），默认 `mock` 通道不产出 JSON，须配置真实模型通道；前端提供 4 个 WRITE 工具授权勾选（默认全不勾选），未授权写操作返回 `ToolNotAllowed / 授权`；项目归档承担冻结语义，无项目审批状态机。
- **工程保障**：Dockerfile 仅覆盖 app（未覆盖 rdmp/gateway，离线依赖步骤也未含 config/rdmp/gateway 的 pom）；无 CI（无 `.github` / `.gitlab-ci.yml`）；前端 `package.json` 无 `test` / `lint` 脚本；rdmp 服务层缺单元测试（仅 ErrorMapping / ApiResponseAndTrace / TransitionAction 测试）；`docs/ARCHITECTURE.md` 未同步 rdmp/gateway/config 与新增工具；`README.md` 模块表未列 `echannel-agent-config`；文档口径存在小冲突（`docs/rdmp-deliverables/11.需求平台管理_决策记录.md` 记 Q6 本期不接 AUDIT，而 `.workbuddy/memory/2026-12-13.md` 写接入；以决策记录与代码事实为准：未接）。
- **测试数据**：`rdmpdb` 中可能残留 `SMOKE_*` 项目/需求、`UITEST-1213`、`REQ-20261213-0018`、`REQ-20261220-0001`（id=34，REVIEWING v2）等；演示前可 DROP 重建或保留。
- **网关**：单点（无高可用）；令牌桶单机进程内（多实例时阈值变为 N×）；`pingRdmp` 与 `/health` 聚合的唯一消费者关系待清理（openspec Open Question）。

---

## 9. 风险与假设

### 9.1 风险

| 编号 | 风险 | 影响 | 等级 | 应对 |
|---|---|---|---|---|
| R-01 | 无鉴权 + `X-User-Id` 可伪造 + 前端 localStorage 可改身份 | 任意操作/越权审批可被误触发 | 高（仅演示可接受） | 明确仅内网；演示前声明「软约束、非安全边界」；禁止公网暴露 |
| R-02 | CORS 全放行且 `allowCredentials(true)` | 任意站点可带凭据访问本地接口 | 高（仅内网） | 仅内网演示；收紧 CORS 列入后续 |
| R-03 | 审批 `ConcurrentHashMap` + check-then-set 竞态 | 并发可双批准/状态错乱 | 中 | 演示单线程操作；后续 CAS/加锁并落库 |
| R-04 | 模型客户端超时不一致（newland 50 分钟、DashScope/Ollama/Agnes 无超时） | 上游挂起耗尽线程/请求无限等待 | 中 | 统一超时与前端超时（在途）；演示时关注服务进程 |
| R-05 | 工作区在途变更未收口（已删 `/routes`，前端仍调用） | 网关只读页报错；演示不完整 | 高（当前工作区） | 演示前完成 openspec 前端收口或回退 `/routes` 删除；提交前跑门禁 |
| R-06 | 网关单点 + 前端无直连兜底 | 网关进程异常时全部页面不可用 | 中 | `demo-up` 快速重启；演示机保持进程存活 |
| R-07 | 审批回调依赖 app 与 Feign 超时（1s/3s）；fallback 实际靠 try-catch | 回调失败只留 CALLBACK 历史，Agent 任务未执行 | 中 | 演示前确认 app 在线；说明降级为设计预期 |
| R-08 | 对话写工具默认拒绝 + 工具调用必经大模型 JSON + 依赖真实模型通道 + 多轮澄清口径变更 | 未勾选授权时 4 个 WRITE 工具被拒；`mock` 通道不产出 JSON，工具调用降级 `ToolCallInvalid / 参数`；模型幻觉/参数不合法直接拒绝；旧断言 `缺少必填字段: ...` 不再输出，改为结构化「待确认字段」 | 中 | 用户在对话页按需勾选 4 个 WRITE 工具授权（默认不勾选）；演示/使用配置真实模型通道（`newland`/`dashscope`/`ollama`/`agnes`）；写操作也可继续走需求页；按新口径核对 UAT 澄清用例 |
| R-09 | Dockerfile 仅覆盖 app、无 CI、前端无 test/lint、rdmp 服务层缺单测 | 交付依赖本地脚本与人工验证，回归风险高 | 中 | 本轮用 `demo-up` + 冒烟脚本；后续补 Docker/CI/测试 |
| R-10 | 文档漂移（ARCHITECTURE 未同步 rdmp/gateway/config；Q6 口径冲突） | 接手者误判现状 | 中 | 以源码/本规格为准；后续同步 ARCHITECTURE 与决策记录 |
| R-11 | P3 单轮占位、串行扇出、无回退；审计仅日志；脱敏不可逆；审批内存态 | 演示「多 Agent」能力有限；重启丢状态；审计无法追溯 | 中 | 演示口径如实说明边界；列为后续迭代 |
| R-12 | 测试数据无删除接口、演示库残留 UAT/smoke 数据 | 演示列表混入历史数据 | 低 | 演示前 DROP `rdmpdb` 重跑 01/02/03；或使用独立演示库 |
| R-13 | newland 内部端点（172.32.153.217:4000）与 token 依赖内网可达 | 真模型模式不可用 | 中 | 提前验证 token/网络；失败时切 `local` 离线演示 |
| R-14 | 单机令牌桶不跨实例；429 code 4290 未加入前端 errorText 映射 | 多实例阈值失真；429 依赖 message 文案展示 | 低 | 单实例演示；后续分布式限流；前端可补映射 |
| R-15 | 需求页关键词占位符与后端仅匹配 title 不一致 | 用户按编码搜索得到 0 条（UAT-7） | 低 | 演示时用标题搜索；后续修正占位符或扩展后端匹配 |

### 9.2 假设

- 演示环境为可信内网，观众理解无鉴权与软约束边界；不会将端口暴露公网。
- 演示机已安装 JDK 21、Maven、MySQL 8（`rdmpdb` 可按脚本初始化）；端口 8080/8081/8084/5173 空闲；`-WithWeb` 前已执行 `npm install`（Node/npm 可用）。
- 使用 `newland` 时 `NEWLAND_AUTH_TOKEN` 已通过环境变量提供且内网可达 `172.32.153.217:4000`；否则使用 `local`。
- 演示数据从空库或已知初始库开始；允许 DROP 重建。
- 单机单实例运行网关，令牌桶进程内即「全局」；`openspec` 在途变更在演示前收口或按 §8.3 回退。
- 本规格以仓库 HEAD `3ab980a` + 工作区现状为事实基准；后续提交变更需同步更新 §8/§9。

---

## 10. 后续迭代建议（分优先级）

### 10.1 演示前 / 立即（P0）

1. **收口在途变更**：完成 `openspec/changes/remove-gateway-view-agent-rate-limit` 前端侧（删网关 Tab / `GatewayView.vue` / `gateway/health.ts`，`api/gateway.ts` 保留 `fetchGatewayHealth`，`http.ts` 超时，chat 180s），运行 `npm run build` 与门禁 `run_all.py`；或回退 `/routes` 删除以恢复基线六视图，确保网关页不 404。
2. **文档同步**：`docs/ARCHITECTURE.md` 补 rdmp/gateway/config 与新工具；`README.md` 模块表补 `echannel-agent-config`、工具数更新为 5、说明 `/routes` 与网关视图的在途变化；统一 Q6 决策口径。
3. **演示数据治理**：提供演示库重置步骤（DROP + 01/02/03）或独立演示 schema；确认 UAT/smoke 数据是否清理。
4. **模型客户端超时统一**：为 DashScope / Ollama / Agnes 增加显式超时；评估 newland 默认 3000000ms 是否按演示/生产场景分层配置。
5. **前端小修**：需求页关键词占位符改为「标题」（或后端扩展匹配 reqCode）；`reviewer` 为空时给出审批按钮不可用说明；清理 `pingRdmp` 死代码（openspec Open Question）。

### 10.2 演示后短期（P1）

- 审批状态机原子化（CAS/锁）并落库、消息通知；审计落库（含字典变更 AUDIT 通道，按 Q6 决策修订）；脱敏可逆映射表。
- P3：真实多轮 ReAct / AgentScope 适配；扇出真并发（先解 `TraceContext` ThreadLocal 透传）+ 降级回退单 Agent；30 条评测样本与基线报告。
- 对话式 RDMP 工具调用：按需支持 `reject`/`rework` 等项目/需求流转动作；为真实模型通道增加结构化 JSON 输出评测样本。
- 工程保障：Dockerfile 覆盖 rdmp/gateway（或统一多服务镜像/编排）；补 CI（`mvn test` + `npm run typecheck/build` + 冒烟脚本）；前端 test/lint；rdmp 服务层单元测试；网关限流 / 前端超时测试与联调证据。
- 网关：多实例/分布式限流（Redis/Bucket4j）、高可用、真鉴权/熔断；`/routes` 下线后的最终接口面文档化。

### 10.3 中长期（P2）

- 需求/项目/评论删除接口（Q5 允许删除终态需求；逻辑删除 + 恢复）、项目编辑/恢复、优先级分布（F02）、评论删除（D03）。
- 需求创建幂等键（Idempotency-Key）；编号连续性优化（如需，需权衡事务）。
- 真鉴权/RBAC 替换 `X-User-Id` 软约束（含前端身份管理）；CORS 收紧；审批/字典/需求完整审计查询。
- 消息通知/@提醒/附件；可配置工作流（如业务需要，突破当前非目标）；字典同义项去重治理。

---

## 11. 待确认问题

| 编号 | 问题 | 影响 | 建议 / 默认 |
|---|---|---|---|
| Q-01 | 在途 `openspec` 变更（移除网关只读页 + Agent 限流 + 前端超时）是否作为本次内网演示的必做收口项？ | 不收口则工作区网关视图 `/routes` 404；收口后前端变五视图（无网关页） | 建议演示前完成前端收口并跑门禁；若演示必须展示网关只读页，则先回退 `/routes` 删除，把移除变更延后 |
| Q-02 | 对话式需求管理是否纳入演示主路径？6 工具与大模型 JSON 链路需要真实模型通道与前端授权勾选，演示成本是否可接受？ | `mock` 通道无法执行任何工具调用；未勾选授权时 4 个 WRITE 工具恒被拒 | 建议主路径用需求页写操作，对话演示 READ_ONLY 查询 + 已勾选授权的写操作；演示前配置真实模型通道（`newland`/`dashscope`/`ollama`/`agnes`） |
| Q-03 | 内网演示环境是否接受当前模型超时现状（newland 50 分钟；DashScope/Ollama/Agnes 无超时）？ | 影响请求挂起与服务稳定性 | 建议本轮统一客户端超时（如 newland 可配默认 60-120s）并落地前端超时（在途） |
| Q-04 | 演示数据库是否要求每次从空库开始并可重建？是否接受测试数据留在演示库？ | 影响演示数据准备与清理脚本 | 建议提供 DROP + 01/02/03 的重置步骤，演示前人工确认执行 |
| Q-05 | 是否需要在本次交付中补齐 Docker 构建对 rdmp/gateway 的支持，或继续以本地 `demo-up` 脚本为准？ | 影响交付形态与运维文档 | 建议内网演示以 `demo-up` 为准；Docker 补齐放 P1 |
| Q-06 | 安全边界是否仅限内网并由演示方确认网络隔离（无鉴权 + CORS 全放行 + allowCredentials）？ | 若误暴露公网风险高 | 建议演示前书面确认仅内网、不暴露公网；后续迭代再收紧 |
| Q-07 | RDMP 决策记录 Q6 口径冲突（`docs/rdmp-deliverables/11.需求平台管理_决策记录.md` 记「本期不接 AUDIT」vs `.workbuddy/memory/2026-12-13.md` 记「接入」）以哪份为准？ | 影响后续审计任务范围 | 建议以决策记录与代码事实为准（本期不接），修正工作记忆 |

# echannel-agent（pyagent）

电子渠道 Agent 能力底座的 **Python 主工程**：FastAPI + LangChain + LangGraph 单进程双端口实现，覆盖对话 ReAct 运行时、RDMP 需求平台、审批工作流（HITL）、A2A/AG-UI 协议与统一网关。

- 行为基线：`openspec/specs/`（当前能力规格）；在途变更：`openspec/changes/`
- 设计与任务：`openspec/changes/python-langchain-echannel-agent/`、`openspec/changes/remove-java-artifacts/`
- 历史产品方案与 Java 时期文档：`docs/`、`spec.md`、`reports/`（仅作历史资料，不再描述当前可运行入口）
- Java/Spring 多模块实现已于 `remove-java-artifacts` 变更中移除；如需查阅或恢复，可从清理前提交 `9a20a06` 或 Git 历史检索。

## 模块结构（`pyagent/`）

| 包/模块 | 职责 |
| --- | --- |
| `pyagent/main.py`、`pyagent/config.py` | 应用入口、环境变量与 `.env` 加载、组合根 |
| `pyagent/gateway/` | 网关应用：前缀路由、CORS、令牌桶限流（9080） |
| `pyagent/runtime/` | 对话运行时：ReAct agent、模型网关（5 后端）、安全守护链、SSE、人设、槽位、工具、结果解构 |
| `pyagent/rdmp/` | 需求平台领域：SQLAlchemy 模型、状态机、req-code 生成、service/router |
| `pyagent/graph/` | LangGraph 审批工作流：双链、HITL、checkpoint、委托分析、查看器 |
| `pyagent/interop/` | A2A 1.0 JSON-RPC、任务落盘存储、AG-UI 事件流 |
| `pyagent/session/` | 会话/对话历史存储（内存/Redis）与 REST 管理接口 |
| `pyagent/errors.py`、`tracing.py`、`tool_registry.py`、`logging_setup.py` | 统一信封与错误码、contextvars trace、工具注册表、日志 |

`echannel-agent-web/` 为保留的 Vue 3 + Vite 前端（独立构建，见下文“前端联调”）；`scripts/mysql/` 为数据库初始化 SQL，`scripts/agent-eval/` 为黑盒评测套件。

## 环境与安装

- 需要 **Python 3.12+**。推荐使用 `uv`（`uv python install 3.12 && uv sync`），也可用标准库 venv。
- 主要依赖：FastAPI、uvicorn、`langchain-core>=1,<2`、`langchain-openai`、`langchain-anthropic`、`langgraph>=1.3,<2`、`langgraph-checkpoint-sqlite`、SQLAlchemy 2.0 + PyMySQL、httpx、redis、pydantic。
- 复制 `.env.example` 为 `.env` 后按需修改（至少确认 `RDMP_DB_URL`/`RDMP_DB_USER`/`RDMP_DB_PASSWORD`、`REDIS_URL` 或 `REDIS_HOST`/`REDIS_PORT`/`REDIS_PASSWORD`、`MODEL_PROVIDER`）。

```bash
uv sync                          # 创建 .venv 并安装依赖（Python 3.12）
# 或：python -m venv .venv && .venv/Scripts/pip install -e .
```

## 数据库初始化

脚本序列固定为 `scripts/mysql/01 → 02 → 03 → 04`（01 建表、02 字典初始化、03 字典项版本列、04 旧库迁移，后两者幂等）。推荐直接使用初始化脚本：

```powershell
.venv/Scripts/python scripts/init_rdmp_db.py            # 按 .env 连接并顺序执行 01..04
```

或手动执行（默认库名 `rdmpdb`、账号 `root`）：

```bash
mysql -h127.0.0.1 -uroot -p < scripts/mysql/01_schema.sql
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/02_dict_init.sql
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/03_dict_item_version.sql
mysql -h127.0.0.1 -uroot -p rdmpdb < scripts/mysql/04_requirement_project_id_nullable.sql
```

## 启动

```powershell
# Windows（推荐）
powershell -ExecutionPolicy Bypass -File scripts/run-pyagent.ps1                 # mock 模式：建库 → 启动 → 跑 eval api,mock
powershell -ExecutionPolicy Bypass -File scripts/run-pyagent.ps1 -ResetDb       # 重建 rdmpdb 后执行
powershell -ExecutionPolicy Bypass -File scripts/run-pyagent.ps1 -Mode real     # 真实 provider 跑 --requires real
powershell -ExecutionPolicy Bypass -File scripts/run-pyagent.ps1 -NoEval        # 只启动（Ctrl+C 停止）

# Linux / macOS / Git Bash
bash scripts/run-pyagent.sh
bash scripts/run-pyagent.sh --reset-db
bash scripts/run-pyagent.sh --mode real
```

手动启动（前台运行，日志直接输出到当前终端）：

```bash
# Windows
.venv/Scripts/python -m pyagent.main

# Linux / macOS
.venv/bin/python -m pyagent.main
```

启动成功后输出 `service.started name=echannel-agent ...`；9080 与 9081 均就绪后，`GET http://127.0.0.1:9080/actuator/health` 返回 `{"status":"UP"}`（包含 MySQL 连通性）。

- **端口**：`9080` 网关入口（令牌桶限流 / CORS / 前缀剥离）；`9081` 内部直连（不限流，评测 base 用）。可用 `PYAGENT_PORT_GATEWAY` / `PYAGENT_PORT_INTERNAL` 覆盖。
- **入口路径**：`/api/agent/**`（对话/管理/会话历史）、`/api/rdmp/**`（需求/评论/历史/统计/字典）、`/api/graph/**`（审批工作流/查看器）、`/api/runtime/**`（runtime A2A/AG-UI）；网关按前缀剥离后路由。
- **健康与管理**：`GET /actuator/health`、`GET /health`（依赖明细）、`GET /api/v1/admin/health/summary`、`GET /api/v1/admin/tools`。
- **主要配置**（环境变量，详见 `.env.example`）：`MODEL_PROVIDER`（`mock`/`dashscope`/`ollama`/`agnes`/`newland`）、`AGENT_SESSION_STORE`（默认 `memory`）、`AGENT_CONVERSATION_STORE`（默认 `redis`）、`GATEWAY_RATE_LIMIT_*`、`AGENT_DELEGATE_ENABLED`、`AGENT_SUBMIT_AFTER_PERSIST`、`DECOMPOSITION_*`、`GRAPH_CHECKPOINT_TYPE/DIR`。配置启动时自动读取根目录 `.env`，且只填充尚未存在的环境变量。

## 前端联调（`echannel-agent-web`）

前端为 Vue 3 + Vite 工程，其 `/api` 代理默认目标仍是旧 Java 网关 `http://localhost:8080`；Java 网关已移除，直接 `npm run dev` 后接口不可用。联调 Python 网关（9080）二选一：

```powershell
# 方式 A：不改源码，启动前指定 Python 网关（PowerShell）
cd echannel-agent-web
npm install
$env:VITE_GATEWAY_URL = "http://127.0.0.1:9080"
npm run dev
```

```bash
# 方式 A：Linux / macOS / Git Bash
cd echannel-agent-web
npm install
VITE_GATEWAY_URL=http://127.0.0.1:9080 npm run dev
```

方式 B：把 `echannel-agent-web/vite.config.ts` 中 `/api` 代理的 `target` 改为 `http://localhost:9080`，再执行 `npm run dev`。修改环境变量后需重启 dev server。访问 `http://localhost:5173`；`VITE_WORKFLOW_WRITE_PATH=on`、`VITE_AGUI_ENABLED=true` 等开关仍生效。前端与 Python 接口的完整适配情况以后续独立变更为准。

## 日志位置

日志由 `pyagent/logging_setup.py` 统一输出到 **stdout**，格式为 `时间 级别 [logger] [traceId=...] 消息`；密钥始终脱敏，INFO 及以上级别另对手机号、身份证等个人信息脱敏。

| 启动方式 | 日志位置 |
| --- | --- |
| `scripts/run-pyagent.ps1` | `reports/pyagent-server.log`（stdout）与 `reports/pyagent-server.err.log`（stderr）；pid 在 `reports/pyagent-server.pid` |
| `scripts/run-pyagent.sh` | `reports/pyagent-server.log`（stdout 与 stderr 合并）；pid 在 `reports/pyagent-server.pid` |
| 手动 `python -m pyagent.main` | 当前终端；需留存时自行重定向，例如 `.venv/Scripts/python -m pyagent.main > reports/pyagent-server.log 2>&1` |

排查时可按 logger 过滤：`pyagent.gateway`（路由/限流）、`pyagent.model`（模型调用）、`pyagent.rdmp`（需求数据访问）、`pyagent.main`（请求拒绝/参数错误/未处理异常）；用同一请求的 `traceId` 串联网关、模型与数据访问日志。

## 测试与验收

### 单元测试与静态检查

```bash
uv run ruff check pyagent tests
uv run pytest -q
# 或：.venv/Scripts/python -m pytest -q
```

`tests/test_rdmp_smoke.py` 依赖可连接的 MySQL 与已初始化的 `rdmpdb`；数据库不可用时该用例报连接错误，属于环境依赖。

### 黑盒评测（复用 `scripts/agent-eval/`，不改套件）

`eval.py` 只支持 CLI 参数：直连 base 指向 9081 前缀，网关指向 9080。

```bash
.venv/Scripts/python scripts/agent-eval/eval.py \
  --base    http://127.0.0.1:9081/api/agent \
  --rdmp    http://127.0.0.1:9081/api/rdmp \
  --graph   http://127.0.0.1:9081/api/graph \
  --runtime http://127.0.0.1:9081/api/runtime \
  --gateway http://127.0.0.1:9080 \
  --requires api,mock \
  --out reports/pyagent-eval-api-mock.md
```

- **分层**：第 0 层 `pytest tests/`；第 1 层 `--requires api`（33 条，无模型调用）；第 2 层 `--requires mock`（22 条，内置 mock 通道回显摘要）；第 3 层 `--requires real`（66 条，真实模型，nightly/人工）。
- **CI 门槛**：`pytest` + `--requires api,mock`（55 条）要求 `FAIL=0 && ERROR=0`；12 条 `expect_defect` 允许 `DEFECT-REPRO`/`DEFECT-FIXED`；6 条 `manual` 需人工评审。
- **real 子集**：用真实 provider（`MODEL_PROVIDER=newland|dashscope`）或自建返回 `tool_calls` 的 OpenAI-compatible 桩；`local_model_stub.py`（文本单对象 JSON）不作为 Python 版验收路径。
- **mock 与 real 不要并行写同一库**：按 `--mode mock` 后再 `--mode real` 顺序执行。

## 已知边界与偏差

- 无鉴权层：操作人取自请求头 `X-User-Id`，仅限内网；`reviewer` 校验（错误码 1008）是防误操作的软约束，不是安全边界。
- 不包含：审计落库、可逆脱敏映射、审批通知、RAG/向量库、多 agent 任务包（对应端点按契约返回 404）、配置中心。
- 工具调用采用 LangChain 原生 `tool_calls`，`scripts/agent-eval/local_model_stub.py` 的文本单对象 JSON 协议不兼容。
- 单进程双端口收敛了历史五进程；裸 `/.well-known/agent-card.json` 与裸 `/a2a` 合并为一份（skills 并集、按参数路由），带前缀路径仍区分 runtime/graph。
- 工作流查看器：结构图生成失败 / 轨迹读取失败分别返回业务码 1011 / 1012（HTTP 200 信封）；不存在实例返回空轨迹。

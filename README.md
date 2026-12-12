# echannel-agent

电子渠道 Agent 能力底座（P0）。JDK 21 + Spring Boot 4.0.8，Maven 多模块 + Vue 3 前端。

对应方案：`AgentScope-Java-落地方案-v2.0.md` 与 `P0-启动清单.md`。

## 模块结构

| 模块 | 职责 | 依赖 |
| --- | --- | --- |
| `echannel-agent-core` | 工具契约、运行时端口、数据分级/脱敏/守门、会话、审批 | 无业务依赖 |
| `echannel-agent-model` | 模型适配：Mock / DashScope / Ollama / agnes / newland（后两者为 Anthropic Messages 协议），统一走出网守门 | core |
| `echannel-agent-tools` | AgentTool 实现，全部只读起步 | core |
| `echannel-agent-app` | 启动模块：HTTP 接入、配置装配、Redis 会话、P3 编排 | core + model + tools |
| `echannel-agent-web` | 前端控制台（Vue 3 + Vite + TS） | 独立构建 |

依赖方向：`app -> tools -> core`，`app -> model -> core`。core 不依赖任何上层。

## 启动

后端（默认 Mock 模型，无需任何外部服务）：

```bash
mvn -q -DskipTests package
java -jar echannel-agent-app/target/echannel-agent.jar
```

前端：

```bash
cd echannel-agent-web
npm install
npm run dev
```

访问 `http://localhost:5173`，Vite 会把 `/api` 代理到 `http://localhost:8081`。

## 关键配置

`echannel-agent-app/src/main/resources/application.yml`：

| 配置项 | 默认 | 说明 |
| --- | --- | --- |
| `agent.model.provider` | `mock` | `mock` / `dashscope` / `ollama` / `agnes` / `newland` |
| `agent.guard.default-class` | `L1` | 默认数据分级；调成 `L2` 即全拦截 |
| `agent.guard.max-payload-bytes` | `32768` | 单次出网体积上限 |
| `agent.session.store` | `memory` | `memory` / `redis` |
| `agent.approval.timeout-minutes` | `10` | 审批超时，超时默认拒绝 |

生产 profile：`--spring.profiles.active=prod`，切换到 DashScope + Redis。

```bash
export DASHSCOPE_API_KEY=sk-xxx
java -jar echannel-agent-app/target/echannel-agent.jar --spring.profiles.active=prod
```

agnes 通道（Anthropic Messages 协议，端点 `https://api.agnes-ai.cn/v1`，模型 `agnes-3.0-flash`）：

```bash
export AGNES_API_KEY=sk-xxx
java -jar echannel-agent-app/target/echannel-agent.jar \
  --agent.model.provider=agnes
# 可选覆盖：AGNES_BASE_URL / AGNES_MODEL 环境变量
```

agnes 与其他通道一样只作为 `RawModelGateway` 装配，全部出网内容仍经 `GuardedModelGateway` 逐条守门（L2 拦截、脱敏、体积上限、审计无旁路）。

内部模型通道（newland，Anthropic Messages 协议代理，Bearer 鉴权，模型 `newland-coding`）：

```bash
export NEWLAND_AUTH_TOKEN=sk-xxx
java -jar echannel-agent-app/target/echannel-agent.jar \
  --agent.model.provider=newland
# 可选覆盖：NEWLAND_BASE_URL / NEWLAND_MODEL / NEWLAND_TIMEOUT_MS（默认 3000000ms）
```

## 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/chat` | 对话 |
| POST | `/api/v1/tasks/run` | P3 任务包执行（可回放、可判分） |
| GET | `/api/v1/admin/health/summary` | 运行摘要 |
| GET | `/api/v1/admin/tools` | 工具清单与权限 |
| GET | `/api/v1/admin/model/ping` | 模型连通性 |
| GET | `/api/v1/admin/approvals` | 待审批列表 |
| POST | `/api/v1/admin/approvals` | 提交审批 |
| POST | `/api/v1/admin/approvals/{id}/decide` | 审批决策 |
| GET | `/actuator/health` | 健康检查 |

请求头可选：`X-Trace-Id`、`X-Task-Id`、`X-User-Id`。缺省时自动生成。

## 验收

```bash
mvn -q test
powershell -File scripts/e2e-smoke.ps1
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
| 模型 | DashScope 主 + Ollama 备 | 已实现 DashScope / Ollama / agnes 三通道，默认 Mock 便于离线开发 |
| 多 Agent | 同进程 Supervisor + Worker | 已闭环：`POST /api/v1/tasks/run` 直接入参 TaskPackage JSON，串行扇出（上限 3），按 `expected`/`acceptance` 规则判分（`TaskEvaluator`：rootCauseIn / evidenceMustContain / forbidden / mustCiteSource / evidenceRequired，score 从 100 起扣，passed 需达阈值且无违禁命中），响应含每个 worker 的 evidence/confidence/actions 与整体 evaluation；未接真实 ReAct 循环 |
| AgentScope 适配 | 单独适配层 | **未接入**，待 API spike 后替换 `DefaultAgentRuntime` |

## 尚未实现（按 P0 清单）

- AgentScope 真实适配（`AgentScopeAdapter`）
- 审计落库（当前输出到 `AUDIT` logger）
- 脱敏可逆映射表
- 任务包评测脚本与 30 条样本
- 审批落库与消息通知

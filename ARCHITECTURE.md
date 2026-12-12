# echannel-agent 架构说明

> 生成日期：2026-12-12　|　适用版本：1.0.0-SNAPSHOT（JDK 21 + Spring Boot 4.0.8）
> 本文描述**当前代码的实际架构**，非目标架构。事实来源为源码与 `pom.xml`，不依赖 README 的历史描述。

---

## 1. 系统定位

电子渠道 Agent 能力底座：把"模型调用 + 工具调用 + 数据守门 + 会话 + 审批 + 多 Agent 编排"封装成统一能力，通过 HTTP 对外提供。默认 Mock 模型开箱即跑，生产可切 DashScope / Ollama。

```mermaid
flowchart TB
    Web[Vue 3 控制台<br/>独立构建 :5173] -->|/api/v1| App
    Client[HTTP 客户端] --> App
    subgraph App[echannel-agent-app · 启动与接入]
        TC[TaskController / ChatController / AdminController]
        P3[P3 编排<br/>TaskRunner → Supervisor → Worker]
        CFG[AgentProperties / ModelGatewayConfig]
    end
    subgraph Model[echannel-agent-model · 模型适配]
        GM[GuardedModelGateway<br/>唯一出网口]
        RAW[Mock / DashScope / Ollama]
    end
    subgraph Tools[echannel-agent-tools · 工具]
        T[ReadConfigSnapshotTool<br/>SummarizeLogTool]
    end
    subgraph Core[echannel-agent-core · 无上层依赖]
        R[契约与运行时<br/>TaskPackage / AgentRequest / AgentReply]
        G[守门<br/>Classifier / Masker / Gatekeeper]
        S[会话 / 审批 / 审计 / TraceContext]
    end
    App --> Model
    App --> Tools
    App --> Core
    Model --> Core
    Tools --> Core
    GM --> RAW
```

**依赖铁律**：`app → {model, tools} → core`，core 不依赖任何上层。已核实 pom.xml：core 无模块依赖，model/tools 各依赖 core，app 依赖三者。无反向调用。

---

## 2. 模块职责

| 模块 | 职责 | 关键包 / 类 |
| --- | --- | --- |
| `echannel-agent-core` | 纯契约层。工具接口与注册表、运行时端口与 DTO、数据分级/脱敏/守门、会话、审批状态机、审计、TraceContext | `core.tool`、`core.runtime`、`core.guard`、`core.session`、`core.approval` |
| `echannel-agent-model` | 模型适配。`RawModelGateway` 三实现（Mock / DashScope / Ollama），`GuardedModelGateway` 装饰器统一守门，`ModelGatewayConfig` 装配 `@Primary` | `GuardedModelGateway.java:17`、`ModelGatewayConfig.java:14` |
| `echannel-agent-tools` | `AgentTool` 实现，只读起步，共 2 个：`ReadConfigSnapshotTool`、`SummarizeLogTool` | `tools/` |
| `echannel-agent-app` | 启动与接入。HTTP Controller、配置属性、Redis 会话、P3 多 Agent 编排、`TraceIdFilter` | `app.web`、`app.config`、`app.session`、`app.p3` |
| `echannel-agent-web` | Vue 3 + Vite + TS 控制台，独立构建，Vite 代理 `/api` 到 `:8081` | `web/src/` |

---

## 3. 核心链路

### 3.1 单 Agent 对话（P0，已验收）

```
POST /api/v1/chat
  → TraceIdFilter 生成/透传 traceId、taskId、userId → TraceContext(ThreadLocal)
  → ChatController 构造 ToolContext → SessionStore 读写会话
  → AgentRuntime.invoke (DefaultAgentRuntime 单轮占位)
  → GuardedModelGateway.chat：逐消息 inspect → 拒绝即抛 ModelAccessDeniedException
      → Raw 模型调用 → AuditLogger 记 ALLOW/REJECT/ERROR（只记哈希与元数据）
  → AgentReply（text + evidence + confidence + degraded）→ ChatResponse
```

### 3.2 多 Agent 任务包（P3，2026-12-12 落盘）

```
POST /api/v1/tasks/run   (TaskPackage JSON 直接入参，不写 SessionStore)
  → TaskController 构造 ToolContext
  → TaskRunner.run：校验 packageId / goal / workers
  → SupervisorAgent.execute：
       workers 截断至 MAX_FANOUT=3 → 顺序 stream 调 WorkerAgent
  → WorkerAgent.execute：
       轮次取 acceptance.maxRounds（缺省 AgentRequest.DEFAULT_MAX_ROUNDS=8）
       → AgentRuntime.invoke → WorkerResult 透传 evidence/confidence/actions
  → TaskEvaluator.evaluate：
       100 起扣；rootCauseIn 未命中 -20、evidence 关键词未命中 -15、
       forbidden 命中 -40、缺证据/缺来源各 -15；
       passed = score>=60 && 无 forbidden && 必填证据齐全
  → SupervisorResult（summary + 判分）→ TaskRunResponse
```

P3 现状要点：`DefaultAgentRuntime` 仍是**单轮占位**，未接 ReAct 循环；扇出是**串行**非并发；`degraded` 仅标记，**无上层回退单 Agent**分支。

### 3.3 工具调用

`AgentTool<T, R>` 接口 → Spring 发现注入 `ToolRegistry`（工具名强制 snake_case、禁止重复）→ `require(name)` 未注册即抛 `ToolNotAllowedException`。`require(name, allowedTools, permissions)` 提供白名单+权限越权校验，但**当前无生产调用方**（仅 AdminController 列举 + 单测），`AgentRequest.allowedTools` 实际未参与校验——这是"默认拒绝"声明与实现之间的一处空转。

---

## 4. 安全设计（实际落地位置）

| 机制 | 实现位置 | 状态 |
| --- | --- | --- |
| 默认拒绝 | `ToolRegistry.java:44-45` 未注册工具抛异常 | 注册层有效；白名单校验层空转 |
| 出网守门 | `GuardedModelGateway.java:30-53`，`ModelGatewayConfig.java:17-20` 装配 `@Primary` | 有效，Raw 通道不暴露为主 Bean |
| L2 拦截 | `DefaultDataClassifier.java` + `DefaultGatekeeper.java` | 有效；L2 命中即拒、不做部分放行 |
| 脱敏 | `DefaultMasker.java`（手机号/证件/银行卡/JWT/AK/内网 IP/邮箱/私钥/Bearer） | 有效；无可逆映射表 |
| 审计 | `Slf4jAuditLogger.java`，只记哈希与元数据 | 仅输出 `AUDIT` logger，未落库 |
| 审批 | `ApprovalService.java`，`pending→approved/rejected/expired` | 仅内存 `ConcurrentHashMap`，无通知、无落库 |
| 链路追踪 | `TraceIdFilter.java` + `TraceContext.java`（ThreadLocal） | 有效；`finally` 中 clear |

**已知硬问题（2026-12-12 review 核实）**

1. **审批身份可伪造**：`TraceIdFilter.java:32` 信任客户端 `X-User-Id` 头；`AdminController.java:99-104` 审批人取 body `decidedBy`。无认证层，任意调用者可伪装审批人。
2. **审批状态竞态**：`ApprovalRequest.java:39-49` check-then-set 非原子；`ApprovalService.decide()` 并发可双批准。`ConcurrentHashMap` 只保证 map 操作原子，不保证 value 内状态变更原子。
3. **模型客户端无超时**：`DashScopeRawModelGateway.java:34`、`OllamaRawModelGateway.java:31` 裸 `RestClient.builder().build()`，外部挂起会耗尽线程。

---

## 5. 配置与运行

| 项 | 值 | 位置 |
| --- | --- | --- |
| 端口 | 8081 | `application.yml:2` |
| 模型 | 默认 `mock`；可切 `dashscope` / `ollama` | `application.yml:38` |
| 守门 | 默认分级 L1，出网上限 32768 字节 | `application.yml:35-36` |
| 会话 | 默认 memory；生产 profile 切 Redis | `application.yml:47` |
| 审批 | 超时 10 分钟，超时默认拒绝 | `application.yml:50` |
| 虚拟线程 | 启用 | `application.yml:17-18` |
| 审计输出 | `AUDIT` logger，INFO 级 | `application.yml:59` |
| 工具开关 | `allow-demo: true`，演示配置工具默认开 | `application.yml:53` |

构建与验收：

```bash
mvn -q test                       # 已核实 EXIT=0，全绿
mvn -q -DskipTests package
java -jar echannel-agent-app/target/echannel-agent.jar
bash scripts/e2e-smoke.sh          # 8 段：health / summary / tools / ping / 脱敏 / L2 / 审批 / P3 任务包
```

---

## 6. 扩展点

| 要扩展什么 | 改哪里 | 约束 |
| --- | --- | --- |
| 新模型通道 | 实现 `RawModelGateway`，加 `@ConditionalOnProperty` | 不要绕过 `GuardedModelGateway` 直接注入业务 |
| 新工具 | 实现 `AgentTool<I,R>` 注册为 Spring Bean | 只读起步；权限用 `Permission` 枚举；命名 snake_case |
| 多轮推理 / AgentScope | 替换 `DefaultAgentRuntime` 实现 `AgentRuntime` | 业务只依赖端口，不依赖具体框架 API |
| 会话持久化 | 实现 `SessionStore` | 当前有 memory / Redis 两实现 |
| 真并发扇出 | 改 `SupervisorAgent.execute` | **前置条件**：先解决 `TraceContext` ThreadLocal 透传，否则审计断链 |
| P3 判分规则 | 改 `TaskEvaluator` 顶部常量 | 纯函数无状态，改常量即可调参 |

---

## 7. 技术债与边界（按处置优先级）

| 级别 | 项 | 说明 |
| --- | --- | --- |
| P0 | 审批身份伪造、状态竞态、模型客户端无超时 | 见 §4 三条；上生产前必须处理 |
| P1 | 工具白名单校验空转 | `require(name, allowedTools, permissions)` 无生产调用方 |
| P1 | 运行时占位 | `DefaultAgentRuntime` 单轮，未接真实 ReAct 循环 |
| P1 | 扇出串行、无回退 | `SupervisorAgent` 顺序 stream；degraded 无回退分支 |
| P2 | 审计未落库、审批内存态、脱敏无映射表 | README"尚未实现"清单已声明 |
| P2 | 无 30 条评测样本与基线报告 | 判分器有规则但缺标准样本集 |
| P2 | 工程治理缺口 | 非 git 仓库；无 CODING_STANDARDS.md / CONTRIBUTING.md / ADR |

---

## 8. 文档维护约定

- 本文描述**当前实现**，与 README（对外说明 + 未实现清单）互补：README 说"应该是什么"，本文说"实际是什么"。
- 改动涉及模块依赖、安全链路、P3 编排、配置默认值时，必须同步更新本文对应章节。
- 架构决策（如"为什么并发放 P1"）应另建 `docs/adr/` 记录，避免散落在聊天记录里。

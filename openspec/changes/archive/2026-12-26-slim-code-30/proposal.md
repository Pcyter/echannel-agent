# Proposal: 精简冗余代码 30%（行为等价重构）

## Why

仓库当前有 8 个 Maven 模块加 1 个前端，共 **9,501 行有效主代码**（已剔除空行与注释，口径见 design 基线表）。其中相当一部分不是业务复杂度，而是同一件事写了两遍：

- app 与 rdmp 各维护一套 Web 信封、异常映射、trace 过滤器（`ApiResponse`、`GlobalExceptionHandler`、`TraceContext`、`TraceIdFilter` 四个类重名）；
- `NewlandRawModelGateway`(222 行) 与 `AgnesRawModelGateway`(114 行) 走同一套 Anthropic Messages 协议，请求体构造与响应解析几乎逐行复制，只有鉴权头、端点、超时和截断重试不同；
- `AgentProperties` 283 行里 80% 是 getter/setter；
- 前端 4 个视图加 4 个面板共 2,934 行，表格、抽屉、表单校验、请求样板反复出现，请求层还并存 `http.ts` / `client.ts` / `gateway.ts` 三种出口。

冗余的真实代价是改动面：同一个响应信封、同一套 trace 传播、同一段兜底异常处理，要在 app 和 rdmp 各维护一份，改一处忘一处就出现两边行为漂移；同一个 Anthropic 响应解析也有两个版本，修 bug 得修两次。本次把这些结构性重复合并掉，**不改任何对外行为**，目标有效行数下降约 30%。

## What Changes

- **新增可复现度量**：`scripts/sloc-report.ps1`，口径固定为 `src` 下 `.java`/`.vue`/`.ts`、剔除空行与注释、剔除 `src/test`、剔除 `node_modules`/`target`/`dist`；基线 9,501 行，目标 ≤6,650 行（-30%）。每阶段结束输出实测数字。
- **先补基线再动刀**：动代码之前，先把关键对外契约钉住——对话（`POST /api/v1/chat`）、会话历史与改名删除、需求创建/流转/评论/历史、字典读写、网关限流与前端超时。后端以契约测试 + `scripts/e2e-smoke.ps1` 为闸门，前端以 `vue-tsc --noEmit` + `vite build` 为闸门。
- **后端结构性合并（行为不变）**：
  - Web 信封 / trace 传播 / 异常处理骨架合并为 `echannel-agent-config` 唯一实现，app 与 rdmp 复用（两者均已依赖 config）；**两侧既有的错误码口径与用户文案保持原样**——app 沿用 400/403/404/503/500 与面向使用者的中文提示，rdmp 沿用 1001/1006/500 业务码，合并的是骨架而不是口径。
  - `AgentProperties` 改 record 结构，配置键 `agent.*` 全部不变。
  - 抽出共享 Anthropic Messages 实现，`newland` 与 `agnes` 只保留鉴权头、端点路径、连接/读超时、截断重试差异。
  - app 内对话适配与用户可见文本拼装（`AgentScopeDialogueRuntime`、`AgentScopeModelAdapter`、`UserFacingText`、`AssistantTextResolver`）收敛为单一职责划分；两个 Redis Store（`RedisConversationHistoryStore` 314 行、`RedisSessionStore` 125 行）抽出共用操作。
  - 前端 `api/client.ts`、`api/gateway.ts` 统一走 `api/http.ts` 单一出口（为网关裸响应增加"不解包"选项，替代独立 fetch 实现）；视图与面板抽出共享的表格、抽屉、表单原语。
- **硬约束（本次不动）**：
  - 部署拓扑不变：网关 8080、app 8081、rdmp 8084 三进程共存，`scripts/demo-up.ps1` 启动方式不变。
  - 对外契约不变：全部 HTTP 路径、状态码、`{code,message,data,traceId}` 结构、业务错误码语义、配置键名与环境变量名。
  - 数据不变：数据库表结构、字典初始数据、MySQL 脚本序列不变。
  - 能力不减：不删除任何现行接口、工具或视图，不删除 `mock` 通道（内网演示依赖）。

## Capabilities

### New Capabilities

（无。本次是纯行为等价重构，不引入新的系统行为，也不改变任何已有能力的可观察结果。）

### Modified Capabilities

（无。对外行为未变，按 spec-driven schema 的约定，本变更在 `.openspec.yaml` 中声明 `skip_specs: true`，不制造只为过校验的假需求。）

## Impact

- **代码范围**：`echannel-agent-app`（2,941 行）、`echannel-agent-rdmp`（1,311）、`echannel-agent-core`（955）、`echannel-agent-model`（730）、`echannel-agent-gateway`（378）、`echannel-agent-config`（112）、`echannel-agent-tools`（140）、前端（2,934）。不新增模块，不删除模块。
- **构建**：新增 `scripts/sloc-report.ps1`；`echannel-agent-config` 增加共享 Web 基础设施类（app、rdmp 的 pom 已有该依赖，无需新增依赖）。
- **接口**：零变更。改完用 `scripts/e2e-smoke.ps1` 全段与契约测试证明。
- **测试**：既有 34 个测试类必须始终全绿；新增对话/需求流转/字典的契约用例。前端零测试现状下，用类型检查 + 构建 + 手工清单兜底。
- **风险与不确定性**：批量重构最容易把"等价"做丢。控制手段是分批、每批全绿、契约先行、每批留存行数快照；如果某模块压不到配额的 70%，如实在变更记录里写明差距，不用删功能凑数字（-30% 是本次确认的目标，不是可以牺牲行为的理由）。

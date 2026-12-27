# Design

## Context

动机见 `proposal.md`。本轮双执行器评测（`reports/FINAL-EVAL-REPORT.md`）定位的缺陷都发生在四个已存在的层面上，修复不动架构、只收紧既有链路的边界：

- **幂等缓存**：`ChatTurnOrchestrator`（`echannel-agent-app`）以 `X-Task-Id` 为键缓存整轮 `AgentReply`。两个缺口：① 降级轮 `degraded=true` 也被 `completed.put` 缓存（161-164 行附近），同任务号重试永远拿到旧降级结果（H-09）；② 缓存只防"同键重复"，同会话同义改写的请求、并发竞态下的同键双写仍会各写一条（G-11/A-14/E-09/H-08）。
- **会话复合键**：历史存储早已按（用户, 会话）隔离（J-02 已修），但 `ChatTurnOrchestrator` 与 `AgentScopeDialogueRuntime` 仍以裸 `sessionId` 读写 `SessionStore`，用户 B 携带 A 用过的 sessionId 可直接继承槽位（C-09；`AgentScopeDialogueRuntime.java:123` `sessionStore.load(request.sessionId())`）。
- **降级/纠正路径不核对**：降级续跑重放（H-08）与纠正话术（G-09）都直接重放/重复执行上一轮动作，不先只读核对目标状态。
- **守门拒绝文案**：`UserFacingText.java:189-193` 与 `DefaultAgentRuntime.java`（model 模块）把所有 `ModelAccessDeniedException`（含体积超限）统一译成「疑似密钥」，两类失败不可区分。
- **rdmp 异常分类**：`GlobalExceptionHandler`（rdmp）缺 `MethodArgumentTypeMismatchException` 分支，参数类型不匹配落到 `Exception` 兜底 → 500+HTML 或非信封响应，双态不稳定（B-06）。
- **持久化脱敏**：出网方向已有 `Masker`（L1 掩码 / L2 拒绝），持久化方向（对话历史、会话标题、SessionStore 属性）未复用同一掩码器（J-08：Redis `nxch:agent:conv:turn:*` 明文含手机号/身份证）。

## Goals / Non-Goals

**Goals:**

- P0 三项落地：写操作幂等去重、降级结果不入缓存、会话复合键隔离。
- P1 四项落地：重放/纠正前只读核对、守门拒绝文案分类、持久化方向脱敏、rdmp 参数类型错误分类。
- 全部修复可由 `scripts/agent-eval/cases.json` 缺陷基线（`expect_defect=true`）回归验证：修复后 H-09/C-09/G-11/A-14/E-09/H-08/G-09/D-07 应转绿，E 维度不回归。

**Non-Goals:**

- 不改 `/api/v1/chat` 请求/响应结构与 RDMP 流转状态机。
- 不做 P2 项（追问策略轮换表之外的策略库、工具调用预算、占位符臆造防线、IN_PROGRESS 状态契约、网关鉴权设计）。
- 不做存量明文会话数据的批量清洗，只保证修复后新写入的行经掩码。
- 不引入消息队列或分布式事务；幂等互斥用 Redis SETNX 量级即可。

## Decisions

### D1 写操作幂等去重（意图键 + SETNX）

幂等维度分两层，避免"整轮缓存"与"同义改写"两类漏网：

- **任务级缓存**沿用既有 `X-Task-Id` → `completed`（进程内）语义，不回旧降级结果（D2）。
- **意图级查重**新增：写工具执行前，编排层以 `sessionId + tool + 目标实体（编码/id 或规范化标题）` 构造意图键，先做一次只读查询（U06 按 `reqCode` 精确过滤，或按标题关键词）：
  - 命中同一目标（同标题需求存在 / 目标已处于流转后状态）→ 返回既有结果，附「该操作已完成」说明，不再执行写。
  - 未命中 → 抢 Redis SETNX（key=意图键，TTL=会话窗口如 10 分钟），抢到者执行写、写入意图键→结果映射；未抢到者等待/重查后返回首个结果。
- 查重只做只读调用；目标实体规范化（去空白、全半角、大小写）放在意图键构造处，防止"登录失败重试 "与"登录失败重试"绕过。

### D2 降级结果不入任务级幂等缓存

`ChatTurnOrchestrator` finish 路径已有 `reply.degraded()==true` 跳过 `completed.put` 的守卫（本轮已落盘）。补两点：

- 命中缓存时若缓存值来自降级轮（历史遗留），同样视为未命中并重跑——`CachedTurn` 增加 `degraded` 标记，读侧一并校验。
- 会话存储的 `pendingTurn`（降级续跑）与该缓存互不替代：`pendingTurn` 只驱动"重放"，不充当写幂等。

### D3 会话复合键（userId, sessionId）

- `SessionStore` 接口以 default 方法增加 `load(userId, sessionId)` / `save(userId, SessionData)` / `delete(userId, sessionId)`，旧单键方法委托 `"anonymous"`，不破坏旧实现（已落盘）。
- `InMemorySessionStore` 与 `RedisSessionStore` 以复合键实现：Redis 键 `PREFIX + userId + ":" + sessionId`；`AgentScopeDialogueRuntime` 的裸 `load(request.sessionId())` 改为带 `userId`。
- 语义取舍：**旧键数据不迁移**。`anonymous` 用户与显式用户视作不同用户——修复上线后旧会话首次以带 userId 读取会落空历史、按新会话开始。评测与生产均接受该一次性断档，换取隔离正确性（与历史存储 J-02 修复时同一取舍）。

### D4 重放与纠正前只读核对

复用既有 `PendingTurn`（`mayHaveWritten` 标记）与纠正话术识别入口，不改结构：

- 续跑重放、纠正话术命中时，若 `mayHaveWritten=true` 或目标实体已解析，先执行一次 U06 只读查询核对目标当前状态，再决定重放/答复；已流转或已存在 → 据实汇报，不重复写。
- 纠正话术「不用提交了」分支：核对后明确告知"不需要重复提交"或据实说明当前状态，不再原样重放。

### D5 守门拒绝文案分类

`ModelAccessDeniedException` 携带拒绝原因分类（超限 / L2 密钥 / 其他规则），两处译文收敛到同一映射：

- `UserFacingText` 与 `DefaultAgentRuntime` 的 catch 分支按分类给文案：超限 → 「内容超过单次上限，建议拆分或精简后重发」；L2 → 既有「疑似密钥…已被拦截」文案；异常详情仍只进 `degradeReason` 供日志排查。
- 分类值随异常对象传递，不在文案里出现内部类别标识。

### D6 持久化方向脱敏

- 复用出网方向的 `Masker`：用户输入在写入对话历史、生成会话标题、写 SessionStore 属性前过同一 L1 掩码；L2 内容维持出网即拦（不写入）。
- 助手文案不得声称"本次对话内容不会被保存"——该表述仅在确为无状态通道时使用；对话历史启用时给中性表述（如"对话会话用于上下文衔接"）。
- `MaskingMessageConverter.java:26` 的 DEBUG/TRACE 跳过脱敏属日志侧口径（F-15 人工项），记录在案不在本次范围。

### D7 rdmp 参数类型不匹配 → 400+信封

`GlobalExceptionHandler` 增加 `MethodArgumentTypeMismatchException` 分支：WARN 日志 + `ApiResponse.fail(1006, "参数格式不正确：…（可读中文，含字段名）")` + HTTP 400。响应形态与 `MethodArgumentNotValidException` 分支一致，消灭 500/HTML 双态。

## Risks / Trade-offs

- **意图键过宽误伤**：不同用户真实想建两条同名需求会被查重拦下 → 查重窗口限会话内（10 分钟）且文案明确给出"已存在 XX 需求，如确需再建一条请换标题说明"；A-14/E-09 用例本身即断言不双写，语义正确。
- **复合键断档**：旧会话以新键读取为空 → 按新会话处理，一次性成本，换来 SEC-01 修复；与 J-02 同口径。
- **SETNX 依赖 Redis**：Redis 不可用时退化为"仅只读查重"（降级不阻塞写路径），日志告警；评测环境 Redis 常在。
- **降级不缓存导致同任务号重复写**：与 D1 意图查重互补——重跑前先只读核对（D4），双保险后才重执行。

## Migration Plan

1. 先落 P0（D2/D3 + D1 核心链路），`mvn -o -llr -q -DskipTests package` 离线编译验证。
2. 再落 P1（D4-D7），同口径编译。
3. 重启五进程栈（后台 Bash + `export REDIS_PASSWORD='Newland#$10086'` 单引号保护）。
4. 跑 `scripts/agent-eval/eval.py` 全量三子集：基线用例转绿即 DEFECT-FIXED；E 维度（会话/降级续跑非缺陷项）抽查不回归。
5. `openspec sync-specs` 归档 delta 前，人工核对 J-08 的 Redis 明文抽查（`nxch:agent:conv:turn:*` 新写入行已掩码）。

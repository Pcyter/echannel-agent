# Proposal

## Why

2026-12-26 双执行器评测（agent-eval 语义评测 40 条 + 确定性套件 121 条，报告 `reports/FINAL-EVAL-REPORT.md`）定位出 3 项 P0 与 6 项 P1 缺陷：写操作无幂等去重（并发/同义重复落库）、降级结果被幂等缓存（重试永远拿到旧降级回复）、对话编排路径跨用户槽位继承（SEC-01 水平越权），以及重放前不查重、上游故障语义混淆、超限误报"疑似密钥"、对话历史明文持久化敏感信息等。缺陷基线用例（H-09/C-09/G-11/A-14/E-09/H-08/G-09/D-07）已固化在 `scripts/agent-eval/cases.json`，可修复后直接转绿验证。

## What Changes

- **写操作幂等去重**：同一会话同一意图的写操作在执行前强制只读查重，窗口内重复请求返回既有结果而非再写一条；并发同 X-Task-Id 场景不得双写。
- **降级结果不入幂等缓存**：`degraded=true` 的回复不写入任务级幂等缓存，同任务号重试可真正重跑。
- **会话编排路径跨用户隔离**：`ChatTurnOrchestrator` 与运行时会话读写按 `(userId, sessionId)` 复合键，用户 B 用同一 sessionId 不得继承用户 A 的槽位/待办意图（对齐历史存储已有的隔离做法）。
- **重放/纠正前只读核对**：降级续跑重放前、纠正话术触发时，先只读核对状态再决定是否写，不重复写。
- **守门拒绝文案分类**：体积超限与 L2 密钥拦截给不同的用户可读文案，不再统一报"疑似密钥"。
- **持久化方向脱敏**：对话历史/会话标题落库前过掩码器，手机号/身份证等不再明文持久化；助手不得声称"对话内容不会被保存"。
- **rdmp 参数类型错误分类**：`MethodArgumentTypeMismatchException` 映射为 400+统一信封，不再 500/HTML 双态。

## Capabilities

### New Capabilities

（无——本次全部落在既有能力的需求变更上）

### Modified Capabilities

- `chat-conversation-history`：新增"持久化前脱敏"需求；会话索引隔离不变。
- `agent-dialogue-memory-reasoning`：槽位跨轮继承增加用户隔离约束；重复追问抑制需求补充"第二次必须换实际策略"场景；降级续跑增加"重放前只读核对"场景。
- `rdmp-dialogue-tool-calling`：新增"写操作幂等与查重"需求；上游故障与"不存在"语义区分的既有口径强化。
- `model-channel-output-integrity`：新增"守门拒绝原因分类文案"需求（超限 vs L2）。
- `rdmp-requirement-management`：未预期异常响应文案需求补充参数类型不匹配 → 400+信封场景。

## Impact

- 代码：`echannel-agent-app`（ChatTurnOrchestrator、ChatController）、`echannel-agent-core`（SessionStore 接口）、`echannel-agent-runtime`（RedisSessionStore、AgentScopeDialogueRuntime、UserFacingText/DefaultAgentRuntime 文案、Masker 复用）、`echannel-agent-rdmp`（GlobalExceptionHandler）。
- 接口兼容：`/api/v1/chat` 响应结构不变；`SessionStore` 接口以 default 方法扩展，旧实现不破坏。
- 回归基线：`scripts/agent-eval/cases.json` 的 12 条缺陷基线 + `docs/agent-test-cases.md`；预期修复项转绿（H-09、C-09、G-11、A-14/E-09、H-08、G-09、D-07），E 维度不回归。
- 不在本次范围（P2 记录在案）：追问策略轮换表、工具调用预算、占位符臆造防线、IN_PROGRESS 状态契约、网关鉴权设计。

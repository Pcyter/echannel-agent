# Tasks

## 1. 槽位状态与会话存储

- [x] 1.1 新增会话槽位模型（意图、已收集字段、字段来源、待确认字段）及其 JSON 序列化；在 `AgentProperties` 增加 `agent.dialogue.history-rounds`（默认 10）。验证：`DialogueSlotsTest` 覆盖序列化往返、用户值覆盖旧值、不同会话隔离。
- [x] 1.2 为工具入参声明字段策略（`REQUIRED_USER` / `GENERABLE` / `OPTIONAL`），将 `rdmp_project_create.projectCode` 标为 `GENERABLE`、`name` 标为 `REQUIRED_USER`，并保留 `ProjectCreateTool` 自身正则校验。验证：`FieldPolicyTest` 断言策略声明与既有校验行为不变。
- [x] 1.3 扩展 `RedisSessionStore` 为 v2 行格式（首行携带 Base64 attributes），`decode()` 兼容 v1 且缺失槽位时给空值。验证：`RedisSessionStoreTest` 覆盖 v1 读取、v2 往返、超 64KB 裁剪后槽位不丢失。

## 2. 规划器多轮上下文与结构化澄清

- [x] 2.1 改造 `LlmToolCallPlanner.plan()` 接收历史消息、槽位快照与上一轮反馈，构造 `system + history(最近 N 条) + user(当前输入)`；当前输入不得重复追加两次。验证：`LlmToolCallPlannerTest` 断言消息序列、截断条数、无历史时按空历史规划。
- [x] 2.2 扩展 `ToolCallPlan` 增加 `missingFields`、`derivedFields`、`usedContext`，`parse()` 从模型 JSON 解析并保留既有 `reason` 兼容。验证：`LlmToolCallPlannerTest` 覆盖结构化澄清解析、非法 JSON、`tool=null` 分支。
- [x] 2.3 调整规划器提示词：允许对标注为可生成的字段在用户授权时输出生成意图，移除「缺少必填字段一律不猜测导致无法追问」的死循环表述，保留 6 工具目录与未知字段拒绝。验证：提示词快照测试断言目录固定为 6 工具、字段策略说明存在。

## 3. 字段补全规则

- [x] 3.1 实现 `GENERABLE` 字段补全：`rdmp_project_create.projectCode` 在用户表达「你来生成 / 自动生成 / 你定」时生成 `PROJ + yyyyMMddHHmmss + 4 位大写十六进制`，来源标记 `system-generated`；不补全 `description` / `owner` 等业务字段。验证：`FieldDerivationTest` 断言正则匹配、长度≤32、无授权表达时不生成、不可推导字段保持缺失。
- [x] 3.2 上游重复编码错误作为可反馈状态触发一次重新生成与再规划，不静默覆盖已有项目。验证：单元测试断言反馈内容包含错误码、重新生成的编码与上次不同、重试次数上限为 1。

## 4. 有界循环运行时

- [x] 4.1 `RequirementDialogueRuntime` 注入 `SessionStore`，实现 `规划 → 校验 → 反馈 → 再规划` 循环，受 `maxRounds` 限制；仅缺 `REQUIRED_USER` 字段或状态无变化时早停；工具执行最多一次。验证：`RequirementDialogueRuntimeTest` 覆盖两轮收敛、状态无变化早停、达到上限返回待确认清单且不伪造成功。
- [x] 4.2 统一回复渲染：文本包含已用上下文、推导字段及来源、待确认字段、思考轮次；`usage` 聚合各轮实际调用，`Confidence` 保持澄清 low / 执行 medium。验证：单元测试断言回复文本关键段落与 usage 合计值，不再出现固定 `Usage.unavailable()`。
- [x] 4.3 授权边界回归：补全字段齐备但未授权 WRITE 仍返回未授权降级；幻觉工具名直接拒绝且不进入下一轮。验证：`RequirementDialogueRuntimeTest` 两条授权用例通过，原有 UAT-4 断言仍成立。
- [x] 4.4 `ChatController` 在 `invoke()` 返回后把槽位快照用 `withAttribute()` 写回同一 `SessionData`，运行时不直接 `save()`。验证：控制器单测断言槽位随 assistant 消息一并持久化，且运行时未额外写会话。

## 5. 集成验证与文档

- [x] 5.1 用截图三轮场景做集成验证（名称先行 → 授权生成编码 → 指代「之前提交过」），断言不再出现缺 `name` / 无法判断意图的澄清。验证：新增集成测试或本地 API 冒烟脚本，三轮对话最终产出可执行项目创建调用。
- [x] 5.2 同步 `spec.md` R-08 / §8.3 与 `docs/rdmp-deliverables/14.UAT测试执行报告.md` 的澄清口径与多轮流程。验证：文档中不再出现旧的单轮 `缺少必填字段` 断言，且引用本变更的规格路径。
- [x] 5.3 运行 `mvn -q test` 与 `openspec validate agent-dialogue-memory-reasoning --type change --strict`。验证：测试全绿、严格校验通过，无未覆盖场景告警。

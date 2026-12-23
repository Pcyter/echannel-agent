# Tasks

## 1. 文案与提示词底座

- [x] 1.1 在 `echannel-agent-core` 新增 `com.nxch.agent.core.runtime.DialoguePersona`：集中平台定位（电子渠道 Agent 能力底座演示助手）、可做/不可做边界、诚实原则、回答结构（结论先行 + 依据/结果 + 下一步 + 待确认 + 置信度文字说明）、禁用术语清单；验证：编译通过，且 `grep -r "排障助手" --include=*.java` 在 `echannel-agent-model`、`echannel-agent-app` 下无命中
- [x] 1.2 在 `echannel-agent-app` 新增 `com.nxch.agent.app.dialogue.UserFacingText`：内部标识 → 中文可读文案 + 下一步建议（覆盖未授权、参数无法理解、幻觉工具、上游 1004/1005/1008、上游不可用、模型通道不可用、L2 拦截、达到轮次上限）；验证：新增 `UserFacingTextTest` 逐条断言，且断言输出不含 `ToolNotAllowed`、`ToolCallInvalid`、`system-generated`、`rdmp_`、`X-User-Id`、`agent.`
- [x] 1.3 `DefaultAgentRuntime` 的 `SYSTEM_PROMPT` 改为取自 `DialoguePersona`，删除排障四段式；验证：新增 `DefaultAgentRuntimeTest` 断言系统提示含「能力底座」且不含「排障」「四部分」，`mvn -pl echannel-agent-model test` 通过

## 2. 运行时：自然回答与友好文案

- [x] 2.1 `LlmToolCallPlanner` 的 JSON 契约增加可选 `answer` 字段并写入提示词（限 300 字、仅 `tool=null` 时使用），解析到 `ToolCallPlan`；验证：`LlmToolCallPlannerTest` 新增用例——带 `answer` 的 `tool=null` 输出被正确解析，缺 `answer` 时返回空值不抛错
- [x] 2.2 `RequirementDialogueRuntime` 在 `tool=null` 且无必填缺失时：优先用 `answer`；为空或解析失败时委托 `DefaultAgentRuntime` 单轮回答并记 WARN；有必填缺失仍走澄清；验证：`RequirementDialogueRuntimeTest` 新增「你能做什么 → 自然回答，不含『终止原因』『思考轮次』」「缺标题 → 仍澄清」两条用例通过
- [x] 2.3 `RequirementDialogueRuntime` 的 `executed()/clarified()/degraded()` 改为经 `UserFacingText` 输出：结论先行、生成字段改「已帮你生成 X：Y（如不合适可以修改）」、去 `X-User-Id`/`system-generated`/内部错误分类；验证：`RequirementDialogueRuntimeTest` 既有断言按新文案更新后全绿，并新增一条禁用词断言覆盖三类回复
- [x] 2.4 `web/GlobalExceptionHandler` 的未预期异常响应改为中文可读文案 + `traceId`，不回传异常类名；验证：`ChatControllerTest` 新增用例断言响应体不含 `Exception`、含 `traceId`

## 3. 前端与静态页

- [x] 3.1 `ChatPanel.vue`：空状态改定位说明 + 3 个示例（「你能做什么？」「查询需求列表」「帮我建一条需求」）、placeholder 改自然语言、授权区改「允许助手执行以下修改（默认不勾选）」+ 中文动作名、`degradeReason` 只展示可读文本；验证：`npm run typecheck` 通过，人工核对页面无「认证失败」「时间窗」「需配置真实模型通道」字样
- [x] 3.2 `src/main/resources/static/index.html` 同步 3.1 的文案与结构；验证：静态页人工核对同上四条，`npm run build` 通过
- [x] 3.3 前端在收到降级回复时展示「发生了什么 + 可以怎么做 + 追踪号」三段式；验证：用 `local`（mock）profile 触发一次模型通道不可用，气泡文案符合三段式且无堆栈

## 4. 文档口径清理

- [x] 4.1 `README.md` 删除 `AgentScope-Java-落地方案-v2.0.md`、`P0-启动清单.md` 悬空引用，并把平台定位表述统一为「电子渠道 Agent 能力底座（内网演示）」；验证：`grep -n "落地方案-v2.0\|P0-启动清单" README.md` 无命中，且文内每个被引用的本地文件 `Test-Path` 为真
- [x] 4.2 `spec.md` 附录 A.2 删除第 12 条（`SummarizeLogTool:40` 疑似误改；当前文件为正常日志摘要描述、`git status` 无该文件改动），并在 §7.1 的 P-03/P-09 标注「已由 qa-positioning-copy 处理」；验证：`grep -n "SummarizeLogTool" spec.md` 无残留待办表述
- [x] 4.3 `docs/需求平台管理-功能需求文档.md` 中 `.ai-collab` 任务卡相关措辞改为产品化表述（如「需求流程管理」）；验证：`grep -n "ai-collab\|任务卡" docs/需求平台管理-功能需求文档.md` 无命中

## 5. 集成验证

- [x] 5.1 `mvn test` 全模块通过，确认文案改动的断言更新未掩盖真实回归
- [x] 5.2 `local`（mock）与 `newland` 两个 profile 各跑一轮三段对话（「你能做什么」「帮我建一条需求」「查询需求」），确认：普通问答为自然回答、澄清只问必需字段、无内部术语、写操作仍受授权约束
  - mock profile：三轮均为自然回答，`degraded=false`、`confidence=MEDIUM`、`actions` 为空，无模板句。
  - newland profile（`newland-coding`，模型延迟 ~2.3s）：
    - 「你能做什么？」→ 自然介绍能力与所需字段，无内部标识；`degraded=false`。
    - 「帮我建一条需求」→ 只追问标题一句 + 「本次未执行任何写入」+ 置信度低说明，无「思考轮次/待确认字段」模板。
    - 补齐标题但 `allowedTools=[]` → 「这项操作会修改数据，需要先授权…本次未执行任何写入。（追踪号：…）」+ `degradeReason=需要授权`，`actions=0`，未落库。
    - `allowedTools=["rdmp_requirement_create"]` → 成功创建 `REQ-20261223-0007`，回复为结论/依据/下一步/已记下的信息/置信度结构，无内部术语。
    - `allowedTools=["rdmp_requirement_query"]`（rdmp 就绪后）→ 结论含总数、状态分布、优先级分布，「依据」用中文动作名「查询需求」，`evidence=1`、`actions=1`。
    - 注：本轮在本地库留下冒烟数据 id=50（`冒烟验证-可忽略`）可删除。
- [x] 5.3 跑 `scripts/e2e-smoke.ps1` 与 `scripts/smoke-rdmp.sh`，确认接口字段零变更、冒烟无回归
  - `scripts/e2e-smoke.ps1`（mock profile）全流程通过，末行 `smoke passed`，响应字段未变。
  - `scripts/smoke-rdmp.sh`（Git bash，rdmp `:8084` + MySQL 就绪）`PASS=26 FAIL=0`，含项目接口 404/1001、需求主链、越权审批 1008、终态 1002、统计 8 键、字典下线。
  - 已知脚本局限：`e2e-smoke.ps1` 第 5 步断言回复必须回显脱敏手机号，该断言与 mock 行为绑定；newland 下模型不会复述号码，脚本在该步 `throw`，与脱敏功能无关（脱敏在 `core/guard/DefaultMasker`，单测全绿）。

## Workflow follow-up

- 归档前跑 `openspec validate qa-positioning-copy --strict`。
- 归档时先把增量规格同步进 `openspec/specs/`（`qa-conversation-copy` 新建、另两个能力用 MODIFIED 覆盖），再移动目录，避免主规格残留被本次推翻的旧口径。
- 归档后由 `agentscope-qa-runtime` 变更承接 `status`/`steps`/`clarification` 契约与运行时开关。

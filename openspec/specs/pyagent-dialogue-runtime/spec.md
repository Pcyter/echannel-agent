# pyagent-dialogue-runtime Specification

## Purpose

定义 Python 对话运行时的对外行为契约：多轮对话与记忆上下文、阶段化进度事件、同步/SSE 流式对话契约、幂等与并发控制、多后端模型抽象与输出完整性、安全守护链与日志脱敏、人设提示词与对话文案、需求查询结果的模型解构。与 `openspec/specs/` 下既有主规范冲突时，以既有主规范为准。

## Requirements

### Requirement: 多轮对话、记忆与阶段事件

系统 SHALL 支持多轮对话，每轮独立构建 agent；最大迭代次数 SHALL 在 `[1,16]` 内钳制，默认 8。规划上下文 SHALL 取该会话最近 N 轮（N 可配置，默认 10）消息，且不得把当前用户输入重复计入历史；历史不可用时 SHALL 按空历史规划、不得报错。每轮推理 SHALL 向用户暴露至多 5 个阶段事件，阶段名取自 `UNDERSTAND`/`PLAN`/`ACT`/`OBSERVE`/`ANSWER`，每个阶段摘要不超过 20 个字符，且不得泄漏内部思考链（chain-of-thought）、系统提示词、工具内部命名、原始敏感入参或配置键。单次请求的「理解→校验→反馈→再判断」循环次数不得超过 `maxRounds`，仅当状态变化（新增已收集信息或收到新反馈）时才进入下一轮；达到上限仍未收敛时 SHALL 以「已处理轮次」这一面向用户的表述说明进展，且 MUST NOT 声称已执行任何操作。同一缺失信息的第二次追问 MUST 改变表达方式（给出候选清单、可复制示例或先做只读检索再确认），MUST NOT 连续两轮输出内容相同的追问。

#### Scenario: 迭代数超上限

- **WHEN** 请求指定 `maxIterations=32`
- **THEN** 系统按 16 执行迭代并正常完成推理

#### Scenario: 默认迭代数

- **WHEN** 请求未指定 `maxIterations`
- **THEN** 系统按 8 执行迭代

#### Scenario: 阶段事件上限

- **WHEN** 一轮推理产生超过 5 个阶段
- **THEN** 用户侧只收到前 5 个阶段事件，且每个阶段摘要长度不超过 20 字符

#### Scenario: 历史上下文带入

- **WHEN** 同一 `(userId, sessionId)` 会话已有 12 轮历史且 N 取 10
- **THEN** 规划上下文只取最近 10 轮且不含当前用户输入，回复体现此前上下文

#### Scenario: 历史不可用时规划

- **WHEN** 会话历史存储不可用
- **THEN** 本轮按空历史规划并正常返回，不返回错误

#### Scenario: 第二次追问改变表达

- **WHEN** 系统已追问过目标需求标识仍未得到有效值
- **THEN** 第二轮回复给出候选需求列表或 `REQ-YYYYMMDD-NNNN` 格式示例，并说明可直接回复序号或编码，不重复同一句追问

### Requirement: 同步与流式对话契约

系统 SHALL 提供 `POST /api/v1/chat` 同步与 `POST /api/v1/chat/stream` SSE 流式两种对话端点。响应 `data` SHALL 返回 `sessionId`、`taskId`、`text`、`status`、`steps`、`clarification`、`evidence`、`confidence`、`actions`、`usage`、`degraded`、`degradeReason`；`status` 取值限定为 `IN_PROGRESS`/`NEEDS_CLARIFICATION`/`COMPLETED`/`DEGRADED`，缺失时 SHALL 视为 `COMPLETED`；旧字段的名称与语义 MUST 保持不变，`status`/`steps`/`clarification` 为新增可选字段（旧客户端忽略它们不受影响）。`steps` SHALL 是有序、每条不超过 20 个汉字的步骤摘要，按发生顺序描述本轮动作，MUST NOT 出现内部工具标识、提示词片段、模型名、轮次变量名或异常类名；流式对话 SHALL 在阶段发生时逐条作为阶段事件推送，并在最终结果事件中仍以 `steps` 完整返回，流式与同步两种通路的 `steps` 逐项一致。`clarification` 仅在需要补充信息时给出 `fields`（字段中文名与用途）与一句可直接照做的 `prompt`，否则缺省或为空。流式响应 SHALL 输出 `thinking`/`result`/`error` 三类帧，`result` 帧数据与同步 `data` 同构，并以 15 秒为间隔发送心跳帧；SSE 的 `data` MUST 使用紧凑 JSON（键值之间无多余空格，原始文本含字面量 `"status":"COMPLETED"` 这类形态）。SSE 在发出第一个业务帧前失败时 SHALL 自动降级为同步调用并返回同一结果；已收到阶段帧后断开不得自动重放可能已执行的写操作，应返回可读错误与 `traceId`，用户以同一 `X-Task-Id` 重试由服务端幂等去重。输入 `input` 非空且不超过 20000 字符，超过或为空 SHALL 返回 HTTP 400 且 `code=400`、`message` 含可读中文（超长含「不得超过」语义）；流式请求的校验错误 MUST 在建立 SSE 流之前以 400 同步返回。整轮超时 SHALL 可配置，默认不低于 120 秒（取 180 秒）并设有上限（收敛到 `[30,600]`）；超时类失败 SHALL 归入「平台暂时不可用」可读分类并附 `traceId`。

#### Scenario: 零帧失败降级

- **WHEN** SSE 流在发出第一个业务帧前断开
- **THEN** 客户端按同步端点重试并得到与流式一致的结果

#### Scenario: 响应字段与阶段状态

- **WHEN** 用户请求查询需求且查询执行成功
- **THEN** 响应 `status` 为 `COMPLETED`、`degraded` 为 false、`steps` 为「理解你的需求」「查询需求列表」这类不超过 5 条的中文动作描述，且 `text/evidence/confidence/actions/usage` 字段存在

#### Scenario: 待确认信息结构化

- **WHEN** 用户只说「帮我建一条需求」而未给出标题
- **THEN** `status` 为 `NEEDS_CLARIFICATION`，`clarification.fields` 含「需求标题」及其用途，`clarification.prompt` 为一句可直接照做的追问

#### Scenario: 流式结果帧与同步同构

- **WHEN** 同一输入分别经 `/api/v1/chat/stream` 与 `/api/v1/chat` 完成且处理阶段相同
- **THEN** 流式 `result` 帧的 `text/status/steps/usage` 与同步响应语义一致，逐条 `thinking` 摘要与最终 `steps` 逐项一致，SSE 原始文本包含紧凑字面量 `"status":"COMPLETED"`

#### Scenario: 流式缓存命中不出 thinking

- **WHEN** 同一 `(userId, sessionId, X-Task-Id)` 的流式请求第二次命中幂等缓存
- **THEN** 响应仍为 `text/event-stream`，只发 `result` 帧，`thinking` 帧数为 0

#### Scenario: 输入过长被拒

- **WHEN** `input` 长度超过 20000 字符或为空
- **THEN** 返回 HTTP 400、`code=400`，`message` 为可读中文（超长含「不得超过」），流式请求在建立 SSE 前返回 400

#### Scenario: 整轮超时可配且有上限

- **WHEN** 未显式配置单轮超时
- **THEN** 默认按 180 秒执行并允许在 `[30,600]` 内配置，超时后返回「平台暂时不可用」类可读提示与 `traceId`

### Requirement: 幂等重试与并发控制

幂等重试 SHALL 以 `(userId, sessionId, taskId)` 三元组为键，仅当请求显式携带 `X-Task-Id` 时启用，60 秒内有效：同键重试 SHALL 返回首次结果而非重新执行；同键并发请求 SHALL 借助互斥（进程内锁或分布式锁）串行化，保证只产生一次写入，其余请求等待后返回同一结果。幂等缓存命中 MUST 仅命中非降级（`degraded=false`）的完成结果；降级结果 MUST NOT 被缓存或作为幂等命中返回，同键重试 SHALL 重新执行。未授权写操作被拦截的轮次 SHOULD 保留待办轮信息但不写会话历史。

#### Scenario: 幂等重试

- **WHEN** 同一 `(userId, sessionId, taskId)` 在 60 秒内重试（即使请求内容变化）
- **THEN** 系统返回首次 `data.text` 等结果而非重新执行，不产生第二次写入

#### Scenario: 并发同任务号不双写

- **WHEN** 同一 `X-Task-Id` 的创建请求并发到达且写工具均已授权
- **THEN** 仅产生一次写入，其余请求返回同一结果或等待合并的结果

#### Scenario: 降级结果不入缓存

- **WHEN** 同一 `X-Task-Id` 的首轮以 `degraded=true` 结束，用户随后以正常输入重试
- **THEN** 系统重新执行本轮并返回正常结果（`degraded=false`），不回放旧降级结果

### Requirement: 多后端模型抽象与输出完整性

系统 SHALL 通过单一 guarded gateway 抽象模型调用，支持 5 种可切换后端：`mock`、`dashscope`（OpenAI 兼容）、`ollama`（原生 `/api/chat`）、`agnes`（Anthropic Messages）、`newland`（Anthropic Messages）；每种后端 SHALL 可配置非零缺省的 connect 与 read 超时。工具调用 SHALL 由模型通过 LangChain 原生 `tool_calls` 发起（与既有主规范 `rdmp-dialogue-tool-calling` 的「模型返回单对象 JSON」约定为 Python 侧有意偏差，记于 design）。输出上限 SHALL 按通道可配置且非硬编码、思维链类通道默认不低于 4096；当输出达到上限被截断（`finish_reason=length`）时，strict 通道（`newland`）SHALL 以翻倍上限重试一次（部署配置 4096→16384，可配），重试受时间预算（默认 90 秒）约束：首次调用耗时已超预算时 MUST NOT 重试；两次均截断时 SHALL 以可读的「回答被截断」结束并给出至少一条可执行下一步与 `traceId`，不抛异常；截断后重试成功时用户文本 MUST NOT 出现截断或重试措辞。通道正常结束但面向用户内容为空时 SHALL 上报输出不完整失败、MUST NOT 构造空的成功回复。服务端诊断日志 SHALL 记录停止原因、内容块类型、用量与 `traceId`；用户文本 MUST NOT 出现停止原因原文、块类型名、通道内部标识或异常类名。发生重试时用量 SHALL 为各次实际调用累加值；不得在确有调用时报告零用量。后端不可达或读取超时时 SHALL 按超时后返回可读失败（归「平台暂时不可用」类）且不泄漏后端内部地址。`mock` 后端 SHALL 回显脱敏后的请求摘要（形如 `[MOCK] ... 请求摘要：<前 80 字>`，含脱敏后号码）。

#### Scenario: 截断重试

- **WHEN** strict 通道首次输出以 `finish_reason=length` 结束且长度等于上限，且首次耗时未超重试预算
- **THEN** 系统以上限翻倍重试一次；若二次成功则返回重试结果且用户文本不出现截断/重试措辞；若二次仍截断则返回可读「回答被截断」提示与下一步

#### Scenario: 首次已耗尽重试预算

- **WHEN** 首次调用被截断但其耗时超过配置的重试预算
- **THEN** 系统不再发起重试，直接以「回答被截断」的可操作提示结束

#### Scenario: 空内容上报

- **WHEN** 通道正常结束但面向用户的内容为空
- **THEN** 本轮以输出不完整失败结束，不产生空的助手消息

#### Scenario: 用量累加

- **WHEN** 首次调用消耗 1024 输出 token 后重试成功再消耗约 1600 输出 token
- **THEN** 本轮响应的输出用量约为两次之和

#### Scenario: 后端不可达

- **WHEN** 配置的模型后端在 read 超时内无响应
- **THEN** 系统返回「平台暂时不可用」类可读错误并附 `traceId`，不泄漏后端内部地址或异常类名

#### Scenario: mock 回显摘要

- **WHEN** 模型通道为 `mock` 且输入含手机号 `13812345678`
- **THEN** 回复文本含脱敏后的 `138****5678` 等请求摘要内容

### Requirement: 安全守护与脱敏

系统 SHALL 在模型出口统一执行数据分级：L1（PII）字段 SHALL 被脱敏后再发送；L2（secret，密钥/凭据类）字段命中时 SHALL 阻断整轮推理（不产生任何模型调用），并说明内容疑似包含密钥类敏感信息、已被拦截且不会外发或保存。脱敏 MUST 覆盖手机号、身份证号、银行卡号、JWT、AK、内网 IP、邮箱、私钥、Bearer token。发往模型的 payload SHALL 不超过 32KB（脱敏后按 UTF-8 字节判断），超出时 SHALL 拒绝/截断并记录，且拒绝文案 MUST 说明内容过长并建议缩短或拆分发送；MUST NOT 把超限、格式不符等非敏感原因统一表述为「疑似密钥」。审计日志 SHALL 仅记录字段 hash 与元数据（通道、耗时、token、是否截断、`traceId`），不记录原文、提示词全文、密钥或令牌。落盘日志 SHALL 经脱敏：`INFO` 及以上级别 MUST NOT 出现手机号、身份证号、姓名、地址原文，任何级别 MUST NOT 输出完整请求体、模型提示词全文、密钥或令牌，定位字段时以字段名、长度、哈希或掩码记录。用户可见的守门文案 MUST NOT 出现内部类别标识、异常类名或规则标识。日志记录 SHALL 为旁路行为，日志失败 MUST NOT 改变业务响应或事务。

#### Scenario: L1 PII 脱敏

- **WHEN** 请求携带 `phone=13800000000`
- **THEN** 发送至模型的 payload 中该字段为脱敏形态，用户侧响应正常，历史/会话持久化同样为掩码形态

#### Scenario: L2 阻断

- **WHEN** 请求携带 `apiKey=sk-abc123...` 等密钥类内容
- **THEN** 系统阻断本轮并返回可读拦截文案（说明已拦截、不会外发或保存）+ `traceId`，不产生任何模型调用，不写入历史

#### Scenario: 超限与密钥文案区分

- **WHEN** 一次输入因超过 32KB 上限被拒，另一次输入命中 L2 密钥规则被拒
- **THEN** 前者文案说明内容过长并建议拆分/精简，不出现「疑似密钥」；后者文案说明疑似包含密钥类敏感信息已被拦截，两者明显不同且不含内部类别名

#### Scenario: 日志脱敏

- **WHEN** 入参含手机号 `13812345678` 并触发 INFO 级业务日志
- **THEN** 日志中该号码以掩码形式出现，检索不到明文号码；模型调用日志只含通道、耗时、token 数与是否截断，不含提示词内容

### Requirement: 人设、禁用词与对话文案

系统 SHALL 注入固定人设系统提示词：身份为「电子渠道 Agent 能力底座演示助手」，能力范围由当前已注册工具及权限生成（不写死能做什么/不能做什么，不得声称已支持能力不可用或未接入能力可用），并包含诚实规则、工具优先使用规则、答案结构（结论→证据/结果→下一步，澄清不超过 3 次）与置信度措辞。用户可见响应 SHALL 过滤内部术语词表（`FORBIDDEN_TERMS`，至少含 `ToolNotAllowed`、`ToolCallInvalid`、`system-generated`、`rdmp_*`、`allowedTools`、`X-User-Id`、`agent.*`、Java 异常类名与堆栈、协议层措辞），命中时替换为可读中文。错误、降级与拦截提示 SHALL 包含「发生了什么 + 你可以怎么做 + 追踪号（`traceId`）」，MUST NOT 展示堆栈、内部类名、内部错误分类或 HTTP 原始错误体；写操作轮 MUST 明确「已执行：{动作与结果摘要}」或「未执行：{原因}」；「已记下的信息」SHALL 只包含用户可核对的业务字段（需求编码、标题、优先级、审批意见等），MUST NOT 包含分页、每页条数、版本号或内部参数键，也 MUST NOT 把模型自行推断的值表述为用户提供；降级提示 SHALL 告知可直接回复「继续」重放本次请求，续跑成功后的回复 MUST NOT 出现「已降级」「重试」等过程性措辞。当对话历史或会话存储启用时，助手 MUST NOT 声称对话内容不会被保存。

#### Scenario: 禁用词过滤

- **WHEN** 模型原始响应包含内部术语 `workflowId` 或 `ToolNotAllowed`
- **THEN** 用户可见响应中该词被替换为可读中文表述（如「流程编号」、面向用户的授权说明），不出现内部标识

#### Scenario: 澄清次数

- **WHEN** 单轮推理中 agent 向用户发起第 4 次澄清
- **THEN** 系统停止澄清并直接给出带「待确认」标记的答案

#### Scenario: 未授权写操作提示

- **WHEN** 用户请求写操作但未授权
- **THEN** 回复说明「这项操作会修改数据，需要先授权」并给出勾选授权后重试的下一步，说明本次未执行任何写入，不出现 `ToolNotAllowed / 授权` 等内部标识

#### Scenario: 截断提示可操作

- **WHEN** 两次截断后本轮未能完成
- **THEN** 提示说明回答因长度限制被截断、建议拆小问题或只问一件事，附 `traceId`，写操作请求明确本次未执行任何写入，且不出现停止原因英文标识或通道内部名称

#### Scenario: 降级续跑提示

- **WHEN** 本轮因模型通道不可用降级
- **THEN** 提示说明未完成、附 `traceId`，并告知回复「继续」即可重试同一问题；用户回复「继续」并重放成功后，回复不再出现降级或重试字样

### Requirement: 需求查询结果解构

系统 SHALL 仅在对话运行时完成只读需求查询、结果非空、查询结果未被截断且本轮无写操作尝试时触发大模型解构；查询为空、查询失败、写操作轮、普通问答以及工作流分析委托轮 MUST NOT 触发。解构开关 SHALL 可配置，关闭时回复口径与引入本能力前一致。解构 SHALL 以约定 JSON（`summary`、`items[{reqCode,title,objective,subtasks,acceptanceCriteria,risks,impactScope}]`、`crossCutting{themes,dependencies,suggestedNextSteps}`）生成，经校验后由运行时渲染为 Markdown（标题、表格、引用与列表）与结论先行的中文解读，MUST NOT 向用户暴露原始 JSON 代码块，并保留既有依据、下一步与置信度说明及「内容由大模型生成，仅供参考」提示。系统 SHALL 只解构本次查询当前页实际返回的需求，条目数不超过配置上限（默认 10 条），每条 `reqCode` 与 `title` MUST 与查询结果一一对应；模型输出结果集之外的编号、编造条目或明显不一致的标题 MUST 被丢弃/拒绝；超过上限时只解构前若干条并在回复中说明；查询结果已因长度上限被标记截断时 MUST NOT 解构。解构提示词与需求数据 SHALL 经既有守门模型网关发出、沿用本轮 `traceId` 并留下审计记录，MUST NOT 绕过检查、脱敏、审计或产生任何需求平台写入，也不改变工具白名单、写授权清单、会话槽位或待办意图。解构失败（非合法 JSON、内容截断、空内容、被安全策略拦截、超时或通道不可用）时 SHALL 保留原始查询结论与依据，只附加一句可读的「解构未完成」提示与 `traceId`，MUST NOT 用原始列表冒充解构结果、MUST NOT 暴露停止原因原文/异常类名/通道内部标识，且本轮 MUST NOT 被标记为执行了写入。实际发生的解构调用用量 SHALL 计入本轮回复用量（未调用时不得伪造），阶段摘要 SHALL 使用不超过 20 个汉字的中文动作描述且不含内部工具命名。系统 SHALL 支持配置解构开关、单次最多解构条数、解构超时与输出上限（均有非零缺省值），解构耗时 MUST NOT 突破本轮整体超时预算。

#### Scenario: 查询到需求后触发解构

- **WHEN** 用户查询需求且工具返回本页非空需求列表，本轮未尝试写操作
- **THEN** 系统对本次返回的需求调用大模型进行结构化解构，回复先给查询结论，随后给出 Markdown 结构化拆解与中文解读，并附「由大模型生成，仅供参考」提示

#### Scenario: 查询为空或写操作轮不解构

- **WHEN** 查询返回 0 条需求，或本轮执行/尝试了写操作、普通问答或工作流分析委托
- **THEN** 系统按既有口径回复，不调用解构模型，不生成子任务或风险

#### Scenario: 关闭解构开关

- **WHEN** 运维将解构开关配置为关闭
- **THEN** 需求查询只返回原有查询结论与摘要，不发起解构模型调用

#### Scenario: 模型编造需求条目

- **WHEN** 查询结果只有 A、B 两条需求，模型 JSON 额外返回编号 C 的条目
- **THEN** 系统剔除 C 条目，只呈现 A、B 的解构结果

#### Scenario: 查询结果被截断不解构

- **WHEN** 查询工具结果已因长度上限被标记截断
- **THEN** 系统不对截断结果做解构，按原查询结论回复并提示可缩小查询范围

#### Scenario: 解构失败保留原始结论

- **WHEN** 解构通道输出无法解析为约定 JSON、超时或不可用
- **THEN** 用户仍看到完整查询结论，并看到可读的「解构未完成」提示与 `traceId`，不出现原始模型文本或异常类名

#### Scenario: 用量与阶段摘要

- **WHEN** 查询轮先执行查询再执行一次解构模型调用
- **THEN** 回复用量为两次实际调用之和，阶段摘要为不超过 20 个汉字的中文动作描述且不含内部工具名；未调用解构时用量只反映查询轮实际发生的调用

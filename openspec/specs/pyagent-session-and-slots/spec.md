# pyagent-session-and-slots Specification

## Purpose

定义 Python 侧会话历史与槽位/意图跟踪的对外行为契约：会话状态与对话历史的存储后端、保留策略、REST 接口、用户级隔离、持久化前脱敏、槽位与意图跟踪（四种字段来源、按工具分域、字段策略）、需求代码实体解析、降级轮（PendingTurn）恢复与续问。与 `openspec/specs/` 下既有主规范冲突时，以既有主规范为准。

## Requirements

### Requirement: 会话状态与对话历史存储及保留

系统 SHALL 提供两套存储：会话状态（`SessionStore`，保存槽位与对话窗口）默认内存、Redis 可选（`session-store=memory|redis` 配置切换，Redis 模式下内存后端不再参与）；对话历史（`ConversationHistoryStore`）默认 Redis（对齐 Java 现状，配置键可切换前缀/库号以便并行 A/B）。会话状态保留策略 SHALL 为 TTL 120 分钟、每会话保留最近 20 轮（可配置）；对话历史保留策略 SHALL 为 7 天（按最后活跃时间）/ 每用户 50 个会话 / 每会话 50 轮，超出时按最旧优先淘汰，并保持索引与实际内容一致。会话列表末条摘要 SHALL 截取 60 字符；默认标题取用户首句 30 码点（空则「新会话」）。分页默认 20、最大 50，`before` 游标为 `updatedAt` 毫秒。单轮消息超过 32KB 时 SHOULD 裁剪 `evidence` 明细。历史写入失败 SHALL NOT 改变当轮对话响应（返回原结果、不重试整轮）；历史存储不可用时列表/详情 SHALL 返回 `available=false` 的空结果与可读提示，不返回堆栈、异常类名或存储实现细节，对话主链路保持可用。`memory` 与 `redis` 两种会话存储下，复合键 `(userId, sessionId)` 的隔离与槽位恢复语义 MUST 一致（Redis 升级兼容旧版本 v1 数据）。

#### Scenario: 超出轮次上限

- **WHEN** 某用户会话历史达到 51 轮
- **THEN** 系统淘汰最旧一轮，保留最近 50 轮

#### Scenario: 后端切换

- **WHEN** 配置启用 Redis 会话状态后端
- **THEN** 会话状态读写全部走 Redis，内存后端不再参与

#### Scenario: 保留期与淘汰

- **WHEN** 某会话最后一次活跃已超过 7 天，或用户已有达到上限的会话数后开始新会话
- **THEN** 过期会话从列表消失、读取其详情按「会话不存在」处理；超限时最久未活跃的会话被淘汰，新会话出现在列表顶部

#### Scenario: 历史写入失败不影响对话

- **WHEN** 历史存储不可用或写入异常
- **THEN** 对话接口仍按原契约返回本轮结果，不返回错误；日志以 `WARN` 记录该降级及 `traceId`

#### Scenario: 历史不可用时打开列表

- **WHEN** 历史存储不可用，用户打开历史列表
- **THEN** 返回 `available=false` 的空列表与可读提示（「历史对话暂时无法加载」一类），不暴露存储实现或键名

### Requirement: 会话管理 REST 接口

系统 SHALL 提供四类 REST 接口：`GET /api/v1/conversations?limit=&before=`（`data.items`、`data.available`、总数；按最近活跃倒序）、`GET /api/v1/conversations/{sessionId}`（`title` 与 `turns`，按时间正序；助手消息携带当时的结果快照，至少含 `text/status/confidence/steps/evidence/clarification/degraded/degradeReason`；用户字段名 `turns[].user`）、`PATCH /api/v1/conversations/{sessionId}`（请求体 `{"title":"..."}`，标题 1–50 码点、去首尾空白后保存；空标题或超长 SHALL 返回 400 可读提示且不改原标题；重命名不改变消息）、`DELETE /api/v1/conversations/{sessionId}`（删除会话、消息与索引，重复删除仍返回 200 幂等）。所有接口 SHALL 按 `X-User-Id` 隔离：列表只返回该用户的会话；跨用户读取、重命名或删除 SHALL 返回 404（按「会话不存在」处理，不透露是否存在）。在未过期的历史会话中继续问答 SHALL 追加到同一 `sessionId` 不新建会话；运行时会话已过期时 SHALL 以历史中最近若干轮消息重建上下文后再作答。

#### Scenario: 跨用户隔离

- **WHEN** 用户 A 请求查看、重命名或删除用户 B 的会话
- **THEN** 系统返回 404

#### Scenario: 历史详情还原结构化结果

- **WHEN** 用户打开一个当时以追问结束或降级的会话
- **THEN** 该轮助手消息仍带待确认信息（`clarification`、状态 `NEEDS_CLARIFICATION`）或降级标记与降级原因，无需再次调用模型即可还原

#### Scenario: 重命名成功与空标题被拒

- **WHEN** 用户提交 `{"title":"渠道酬金对账"}`，随后提交只含空格的标题
- **THEN** 前者 200 且列表与详情的 `title` 一致、消息不变；后者 400，标题保持原值并提示「标题不能为空」

#### Scenario: 删除幂等

- **WHEN** 用户对同一会话连续执行两次 DELETE
- **THEN** 两次均返回 200；随后列表不再出现该会话、读取其详情返回 404

#### Scenario: 续问沿用原上下文

- **WHEN** 用户打开两天前的会话并追问「那第二条呢」
- **THEN** 回答基于该会话此前的内容，消息追加在原会话中，列表仍只有一条该会话

### Requirement: 对话历史与会话标题持久化前脱敏

系统 SHALL 在把用户输入写入对话历史、会话属性、会话标题与持久化会话存储之前，对内容执行与出网方向一致的敏感信息掩码：手机号、身份证号、银行卡号、邮箱、内网 IP 等 L1 数据 MUST 以掩码形式持久化；L2 密钥类数据（私钥、JWT、Bearer 令牌等）MUST NOT 进入持久化存储（在出网前被拦截且不写入历史、会话属性与标题）。会话标题由用户首条消息截断生成时同样 MUST 先脱敏。只要对话历史或会话存储启用，助手回复 MUST NOT 声称对话内容不会被保存。

#### Scenario: 手机号与身份证不明文落历史

- **WHEN** 用户在对话中发送包含手机号与身份证号的文本且对话历史存储可用
- **THEN** 通过历史查询接口读回的用户消息、会话标题以及持久化存储中的原文均为掩码值，不出现完整手机号与身份证号

#### Scenario: 密钥类内容不持久化

- **WHEN** 用户发送 PEM 私钥、JWT 或 Bearer 令牌等 L2 内容
- **THEN** 该内容在出网前被拦截，且不写入对话历史、会话属性与标题

### Requirement: 槽位、意图与字段来源

系统 SHALL 按工具分别保存 `DialogueSlots`（每个工具一组槽位，一个工具的字段 MUST NOT 被另一个工具的轮次继承使用），并记录每个字段的来源：用户原话、上游工具结果、解析所得的实体、模型推断四种之一。系统 SHALL 在同一会话内持久化当前 `DialogueIntent` 与已收集槽位，后续轮次合并使用；用户后续显式给出的值 SHALL 覆盖同名旧槽位。槽位与会话状态的读写 SHALL 以 `(userId, sessionId)` 复合键为界：同一 `sessionId` 必须绑定到收集它的用户，其他用户即使携带相同 `sessionId` 请求，MUST NOT 恢复、合并或延续该会话的槽位与待办意图，MUST 按全新会话处理。只有用户明确表达或由上游结果确认的字段才可展示为「已记下的信息」；模型自行填入的自由文本（如关键词、标题）在用户原话与工具结果中都找不到依据时 MUST NOT 写入槽位；分页、版本号等调用参数 MUST NOT 写入槽位，也 MUST NOT 出现在用户可见摘要中。系统 SHALL 按工具的字段策略（`REQUIRED_USER` / `REQUIRED_RESOLVABLE` / `OPTIONAL`）定向追问，仅追问缺失必填字段、不重复已提供字段；`REQUIRED_RESOLVABLE` 字段在上下文已解析出唯一值时应自动填充、不再追问；可推导字段应标注来源为系统推导或模型推断。

#### Scenario: 必填槽位缺失

- **WHEN** 用户触发 `rdmp_requirement_create` 但未提供 `title`
- **THEN** 系统仅追问 `title`，不重复已提供的其他字段

#### Scenario: 可解析槽位

- **WHEN** `reviewer` 字段标记为 `REQUIRED_RESOLVABLE` 且上下文已解析出唯一值
- **THEN** 系统自动填充，不再追问

#### Scenario: 同 sessionId 不同用户不串槽位

- **WHEN** 用户 B 携带用户 A 使用过的 `sessionId` 发起请求
- **THEN** 系统按全新会话处理，不恢复 A 的槽位与待办意图

#### Scenario: 模型自造值不落槽

- **WHEN** 模型自行填入的标题或关键词在用户原话与工具结果中都没有依据
- **THEN** 该值不写入槽位，也不在「已记下的信息」中呈现

### Requirement: 需求代码实体解析

系统 SHALL 将用户输入中的 `REQ-YYYYMMDD-NNNN` 格式或纯数字 id 解析为唯一需求实体，解析来源包括用户原话、上轮工具结果与会话历史。唯一命中时后续查询、审批、驳回 SHALL 直接使用该实体、不再索取已出现过的标识；解析为 0 条时 SHALL 说明「该编码在需求平台中查不到」并给出可选下一步；解析为多条时 SHALL 列出候选并给出可复制的格式示例，不自动选择；同一轮同时给出编码与数字标识且指向不同需求时 MUST NOT 执行流转，先说明冲突并请用户确认以哪一个为准。版本冲突（业务码 1005）SHALL 提示用户确认后重试，绝不自动重试。

#### Scenario: 唯一命中

- **WHEN** 输入 `REQ-20261230-0042` 且库中仅一条匹配
- **THEN** 系统锁定该需求并继续，不再次向用户索取标识

#### Scenario: 歧义命中

- **WHEN** 纯数字 `42` 命中 3 条需求
- **THEN** 系统返回候选列表并要求用户给出完整 `REQ-YYYYMMDD-NNNN`

#### Scenario: 编码与数字标识冲突

- **WHEN** 用户在同一轮同时给出编码与数字标识且指向不同需求
- **THEN** 系统不执行流转，先说明冲突并请用户确认以哪一个为准

### Requirement: 降级轮恢复与续跑

当某轮因超时、后端不可用等原因降级时，系统 SHALL 记录降级轮 `PendingTurn`（原输入与 `mayHaveWritten` 标记），并允许用户通过「继续」或「重试」原样重放原始输入。若该轮可能已产生写操作（`mayHaveWritten=true`），重放前 SHALL 以只读方式复核当前状态（查询目标是否已创建/已流转），发现已写入则告知用户既有结果、不重复写入。用户以纠正性话术（如「重新来」「再来一次」「刚才那个不对」）发起时，SHALL 先只读核对当前状态再决定后续，不未核对就重复执行或重复追问。无待续轮时收到「继续/重试」SHALL 明确说明没有可续跑的请求。续跑成功后的回复 MUST NOT 保留「已降级」「重试」等过程性措辞。

#### Scenario: 可能已写入的重放

- **WHEN** 降级轮标记 `mayHaveWritten=true` 且用户选择重试
- **THEN** 系统先以只读查询复核目标状态，发现已写入则告知用户而非重复写入

#### Scenario: 简单重放

- **WHEN** 降级轮记录原输入，用户回复「继续」
- **THEN** 系统原样重放原始输入并返回本轮结果，不出现「有什么可以帮您」类兜底句

#### Scenario: 无待续轮

- **WHEN** 当前会话没有待续跑的降级轮，用户回复「继续」
- **THEN** 系统说明没有待续处理的请求，并请用户重新描述问题

#### Scenario: 纠正话术先核对

- **WHEN** 用户说「重新来」而上一轮已创建了一条需求
- **THEN** 系统先只读查回该需求当前状态并据此说明，不重复创建

# pyagent-rdmp-domain Specification

## Purpose

定义 Python 侧 RDMP 需求管理领域与对话工具的对外行为契约：8 动作需求生命周期状态机、需求 CRUD 与每日 req-code 生成器、评论/历史/统计、字典管理与使用保护、统一响应信封与稳定业务错误码 1001–1010（含 HTTP 映射）、对话工具目录与写工具默认拒绝授权、严格参数绑定、写前幂等查重、审批/驳回三段编排。与 `openspec/specs/` 下既有主规范冲突时，以既有主规范为准。

## Requirements

### Requirement: 需求生命周期状态机

系统 SHALL 实现表驱动的 8 动作需求生命周期状态机（动作名与既有契约一致）：`submit_review`（DRAFT→REVIEWING）、`approve`（REVIEWING→SCHEDULED）、`reject`（REVIEWING→REJECTED）、`rework`（REJECTED→DRAFT）、`start_dev`（SCHEDULED→DEVELOPING）、`accept`（DEVELOPING→ACCEPTED）、`close`（ACCEPTED→CLOSED）、`cancel`（任意非终态→CANCELLED）。终态 `{CLOSED, CANCELLED}` 上的任何动作 SHALL 返回业务码 1002 且状态不变。`approve`/`reject` SHALL 仅评审人可执行（否则业务码 1008：`reviewer` 非空时须等于操作人，为空时操作人不得为 `reporter` 以防自审）。`accept` SHALL 写入 `acceptDate`（Asia/Shanghai 日期）。终态需求禁止编辑（业务码 1007）。状态流转 SHALL 记录 `TRANSITION` 历史（含动作、前后状态、remark、操作人）并校验乐观锁版本（冲突 1005）。

#### Scenario: 非法状态迁移

- **WHEN** 对 `SCHEDULED` 需求执行 `approve`
- **THEN** 系统返回业务码 1002（HTTP 400），需求状态不变

#### Scenario: 非评审人审批

- **WHEN** 非评审人用户执行 `approve`
- **THEN** 系统返回业务码 1008（HTTP 400），需求状态不变

#### Scenario: 取消任意非终态

- **WHEN** 对任意非终态（如 `REVIEWING`、`DEVELOPING`）需求执行 `cancel`
- **THEN** 需求进入 `CANCELLED` 并记录 `TRANSITION` 历史

#### Scenario: 验收写入 acceptDate

- **WHEN** 对 `DEVELOPING` 需求执行 `accept`
- **THEN** 状态变为 `ACCEPTED`，`acceptDate` 为当日日期（Asia/Shanghai）

#### Scenario: 终态不可编辑

- **WHEN** 对 `CLOSED` 或 `CANCELLED` 需求执行编辑
- **THEN** 系统返回业务码 1007

### Requirement: 需求 CRUD 与 req-code 生成

系统 SHALL 提供需求创建、分页查询、详情与更新。创建时 `title` 必填（缺失或空白 → 业务码 1006，需求不落库）；`type`/`priority` 须通过字典编码校验（非法或已停用字典项 → 1006；编辑时仅校验发生变更的字典项且不写 UPDATE 历史）；`reviewer` 为自由字符串、不校验「已注册」；`reporter`/`operator` 取自 `X-User-Id`（缺省 `anonymous`），不由请求体传入；创建后状态为 `DRAFT`。req-code SHALL 自动分配为每日递增的 `REQ-YYYYMMDD-NNNN`（Asia/Shanghai）：`UPDATE t_req_code_seq SET seq = LAST_INSERT_ID(seq + 1) WHERE stat_date = ?`，0 行时 `INSERT IGNORE` 后再执行，同一连接 `SELECT LAST_INSERT_ID()` 取号；`uk_req_code` 冲突时外层最多重试 3 次。分页查询 SHALL 支持 `status`/`priority`/`type`/`keyword`/`reqCode` 过滤（条件为「与」关系；`reqCode` 精确匹配、不得退化为标题模糊），分页默认 20、页大小 ≤100、按 id 倒序，返回 `total` 与 `records`。详情 SHALL 返回字典标签与颜色翻译、`version`、`acceptDate`、阶段字段（不返回项目维度数据）。更新 SHALL 校验乐观锁 `version`（冲突 → 1005，不自动重试并提示用户确认），记录字段级 diff 的 `UPDATE` 历史，可编辑字段为 `title`/`description`/`type`/`priority`/`owner`/`reviewer`/`expectDate`。

#### Scenario: 创建必填校验

- **WHEN** 创建请求缺少 `title`
- **THEN** 系统返回业务码 1006（HTTP 400），需求未落库

#### Scenario: 乐观锁冲突

- **WHEN** 更新时携带的 `version` 落后于库中当前版本
- **THEN** 系统返回业务码 1005（HTTP 400），由用户确认后再试，不自动重试、不写历史

#### Scenario: 需求不存在

- **WHEN** 查询不存在的需求 id
- **THEN** 返回 HTTP 404 + 业务码 1001

#### Scenario: 按 reqCode 精确过滤

- **WHEN** 以 `reqCode=REQ-20261213-0006` 查询
- **THEN** 只返回编号完全匹配的记录（total 为 1）；编码不存在时返回空列表且 total 为 0（不返回错误码）

#### Scenario: 编辑仅校验变更字典项

- **WHEN** 只修改 `title` 而未改动 `type`/`priority`
- **THEN** 不因未变更的旧字典项而拒绝，更新成功并写 `UPDATE` 历史

#### Scenario: 字典编码非法

- **WHEN** 创建或编辑时把 `type` 改为不存在的字典编码
- **THEN** 返回业务码 1006 且不写库/不写 `UPDATE` 历史

### Requirement: 评论、历史与统计

需求 SHALL 支持追加式评论（不可删改；删除评论端点返回 HTTP 405，评论不可删除）、评论按时间正序、评论不脱敏、终态需求仍可评论；新增评论 SHALL 写 `COMMENT` 历史。历史 SHALL 记录 `CREATE`/`UPDATE`/`TRANSITION`/`COMMENT` 审计轨迹并按时间倒序返回。统计接口 SHALL 按 8 个需求状态返回各类计数（无数据的状态计 0，全局口径，不接受项目过滤）。

#### Scenario: 追加式评论

- **WHEN** 对已有评论执行删除
- **THEN** 系统返回 405（方法不允许），评论不可删除

#### Scenario: 统计口径

- **WHEN** 调用统计接口
- **THEN** 返回 8 个状态的计数（缺失状态为 0），总数为各状态之和

### Requirement: 字典管理与使用保护

系统 SHALL 内置 3 类字典：`REQ_TYPE`、`REQ_PRIORITY`、`REQ_STATUS_LABEL`（不含 `PROJECT_STATUS`）。字典管理 SHALL 支持类型/字典项查询、新增、修改、启用/停用；字典编码在同一类型内唯一（重复 → 业务码 1010）；单类字典项数量上限 200（超出 → 1006）；字典项更新 SHALL 校验乐观锁版本（冲突 → 1005）。字典项被需求引用（扫描 `t_req_requirement` 的 `type`/`priority`/`status` 与 `t_req_history` 的 `field + old_value/new_value`）时停用/删除 SHALL 返回业务码 1009，字典项保持原状态。

#### Scenario: 使用中的字典项停用

- **WHEN** 停用一项已被 5 条需求引用的字典项
- **THEN** 系统返回业务码 1009（HTTP 400），字典项保持启用

#### Scenario: 字典编码重复

- **WHEN** 在同一字典类型下新增已存在的 `item_code`
- **THEN** 返回业务码 1010

### Requirement: 统一响应信封与错误码

所有 REST 接口（除明确说明的 HTTP 404/405/429/500 语义）SHALL 返回 `ApiResponse{code, message, data, traceId}` 信封；`traceId` SHALL 回显请求的 `X-Trace-Id`（缺失时生成）。业务错误 SHALL 使用稳定错误码并就不同错误映射 HTTP 状态：业务码 1001（需求/字典项/字典类型不存在）→ HTTP 404；业务码 1002/1005/1006/1007/1008/1009/1010 → HTTP 400；未预期异常 → HTTP 500 + `code=500` + 固定中文文案；`message` SHALL 为可读中文，不泄漏异常类名、堆栈、SQL 或内部地址；`code=0` 表示成功、`message="ok"`。

#### Scenario: 未知异常兜底

- **WHEN** 内部抛出未分类异常
- **THEN** 返回 HTTP 500、`code=500`、固定中文提示与可追溯 `traceId`，响应体不含堆栈或异常类名

#### Scenario: 资源不存在映射 404

- **WHEN** 读取不存在的需求 id
- **THEN** 返回 HTTP 404 与 `code=1001`

### Requirement: 对话工具目录与权限

系统 SHALL 暴露对话可调用的工具目录：`rdmp_requirement_create`、`rdmp_requirement_query`、`rdmp_requirement_query_by_code`、`rdmp_requirement_approve`、`rdmp_requirement_reject`（需求工具）以及演示工具 `read_config_snapshot`、`summarize_log`；工具目录接口 SHALL 返回每个工具的 `name`、`permission`（`READ_ONLY`/`WRITE`）、`timeoutSeconds`、`maxResultBytes`、`description`。`rdmp_requirement_query`、`rdmp_requirement_query_by_code`、`read_config_snapshot`、`summarize_log` 为 `READ_ONLY`，默认放行；`create`/`approve`/`reject` 为 `WRITE`。模型 MUST 只从目录中选择工具，目录之外的工具名 SHALL 被拒绝且不产生任何写入（`ToolNotAllowed / 授权`、零写入）。`rdmp_requirement_query_by_code` 为只读精确查询工具：入参 `reqCode` 精确匹配、不得退化为标题模糊，返回编号、标题、当前状态与版本号；未命中返回空结果（0 条）并说明不存在、不抛错；缺 `X-User-Id` 或 `X-Trace-Id` 时按默认拒绝返回 `ToolNotAuthorized`、零写入；该工具 MUST NOT 出现在写授权勾选清单中。

#### Scenario: 写工具未授权

- **WHEN** 用户请求 `allowedTools=[]` 且 agent 触发 `rdmp_requirement_create`
- **THEN** 工具调用被拦截，返回可读中文「需要授权」说明，不产生数据库写入

#### Scenario: 写工具显式授权

- **WHEN** 请求 `allowedTools=["rdmp_requirement_create"]`
- **THEN** agent 可调用该工具并正常写入

#### Scenario: 仅授权审批时驳回被拒

- **WHEN** `allowedTools` 仅含 `rdmp_requirement_approve` 且用户要求驳回
- **THEN** 驳回调用按未授权拒绝，审批仍可用

#### Scenario: 目录外工具被拒

- **WHEN** 模型触发目录之外的 `rdmp_project_create` 等工具名
- **THEN** 系统拒绝该调用、`ToolNotAllowed / 授权`、不产生任何上游调用

#### Scenario: 按 reqCode 精准查询

- **WHEN** 以存在的 `REQ-20261224-0001` 与合法身份调用 `rdmp_requirement_query_by_code`
- **THEN** 返回该需求的编号、标题、当前状态与版本号且零写入；不存在的编码返回空结果并说明不存在；缺 `X-User-Id` 或 `X-Trace-Id` 返回 `ToolNotAuthorized`

### Requirement: 写工具默认拒绝授权与严格参数绑定

写操作（`rdmp_requirement_create`/`approve`/`reject`）SHALL 默认拒绝执行：仅当请求的 `allowedTools` 显式包含该工具时，agent 才 MAY 调用；未授权时 SHALL 返回可读中文「需要授权」并说明本次未执行任何写入，不抛异常、不产生上游调用。工具参数 SHALL 按各工具强类型输入严格绑定：模型给出的未知字段或无效类型 MUST 被拒绝，降级为 `ToolCallInvalid / 参数` 且零写入；上游 RDMP 返回的错误码 SHALL 在 `evidence` 中如实呈现、不伪造成功。每次执行工具调用 SHALL 经 guarded 模型网关留下 `model.chat` 审计记录，回复以工具名为 `evidence` 来源。驳回需求 MUST 携带非空评审意见；意见缺失或仅空白时系统 SHALL 先追问意见、MUST NOT 执行流转；对话新建需求未指定审批人时 SHALL 默认取当前操作人（显式指定则使用指定值），MUST NOT 以空审批人提交。审批或驳回请求 SHALL 在同一轮意图内完成「解析目标需求 → 预检状态与版本 → 执行流转 → 汇报结果」四步，MUST NOT 在预检之后把查询结果当作本轮最终答复；预检不满足前提时 MUST NOT 执行流转，并说明当前状态与可行动作；上游因版本过期拒绝时 SHALL 取回最新状态与版本、说明发生并发修改，并在用户确认后重试。查询返回 0 条时 SHALL 区分「没有符合条件的需求」与「指定的编码不存在」两种情况并给出可执行下一步，MUST NOT 只回复总数为 0。

#### Scenario: 未知参数被拒

- **WHEN** 模型触发工具调用时携带该工具输入未定义的参数字段
- **THEN** 系统拒绝调用、`ToolCallInvalid / 参数`、零写入

#### Scenario: 驳回缺少意见

- **WHEN** 用户只说「驳回这条需求」而未给意见
- **THEN** 系统追问驳回意见，本轮不执行任何流转，并说明驳回必须写明原因

#### Scenario: 新建默认审批人

- **WHEN** 用户在对话中要求新建需求且未提及审批人、已授权写操作
- **THEN** 创建请求携带当前操作人作为审批人，需求创建成功

#### Scenario: 一次对话完成审批

- **WHEN** 用户说「做审批 REQ-20261213-0006，同意执行」且该需求处于评审中
- **THEN** 本轮直接完成解析、预检与流转，回复给出流转前后状态

#### Scenario: 查询空结果诊断

- **WHEN** 用户以需求编码查询而结果为空，或按状态与优先级组合查询无命中
- **THEN** 分别说明「该编码在需求平台查不到」或「当前条件下没有需求」并给出放宽条件的建议

### Requirement: 写操作执行前幂等查重

对话编排层 SHALL 在执行任一写工具（创建、审批、驳回）前做只读查重：同一会话在近期窗口内对同一目标实体的同类写意图，若目标已完成流转或已存在等价记录，MUST 返回既有结果并明确说明「该操作已完成」，MUST NOT 再执行一次写操作。携带同一 `X-Task-Id`（或同会话同意图）的并发重复请求 MUST 借助抢占式互斥（进程内锁或分布式锁）保证只产生一次写入，其余请求等待后返回既有结果或合并结果。查重仅使用只读接口，MUST NOT 依赖前端禁用或用户自觉。幂等缓存 SHALL 仅命中非降级（`degraded=false`）的完成结果，降级结果 MUST NOT 被缓存或作为幂等命中返回。查重阶段不得产生写操作。

#### Scenario: 同义请求不重复落库

- **WHEN** 用户创建「登录失败重试」需求成功后，两轮内换措辞再提同一标题的需求
- **THEN** 系统识别为同一目标，返回既有需求的编号与状态并说明已存在，需求总数不变

#### Scenario: 并发同任务号不双写

- **WHEN** 两个携带相同 `X-Task-Id` 的创建请求同时到达且写工具均已授权
- **THEN** 仅产生一次成功写入，需求总数恰好多 1 条，另一请求返回同一需求的既有结果

#### Scenario: 降级后重试重跑

- **WHEN** 同一 `X-Task-Id` 的首轮以 `degraded=true` 结束，用户随后重试
- **THEN** 系统重新执行本轮而不是返回缓存的降级回复

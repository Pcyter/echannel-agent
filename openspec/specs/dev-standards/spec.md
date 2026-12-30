# dev-standards Specification

## Purpose

把"本项目代码该怎么写"从个人经验与散落文档，收敛成一份**可判定、可引用、可演进**的开发约束：条款有档位与编号，项目特有条款有代码事实作依据，评审能按编号给出阻断结论，冲突时以代码为准并留痕，且只有一份正文可被 AI 与人都读到。

## Requirements

### Requirement: 条款必须分档且可判定

规约的每条规则 SHALL 归入【强制】【推荐】【参考】之一，并带唯一编号（`A<章>-<序>`＝阿里基线、`P<域>-<序>`＝本项目铁律、`B<序>`＝技术选型边界，形如 `P2-3`、`B4`）。【强制】条款 MUST 能以"是/否"判定，MUST NOT 出现"尽量""注意""合理"等无法判定的表述；无档位的叙述性文字不得写在条款区。

#### Scenario: 评审引用到条

- **WHEN** 评审人指出某处直接 `new RestClient.builder().build()` 调用模型通道
- **THEN** 结论可写成"违反 P2-1（模型必须经 `GuardedModelGateway`）"，被评审人无需再读整篇文档即可定位要求

#### Scenario: 无法判定的规则不入条款

- **WHEN** 待写条款为"日志要写得清晰易懂"
- **THEN** 该句不得以【强制】形式落条款，须改写为可判定条件（如"每条业务日志 MUST 含 `traceId`、业务标识与结果"）或降为【参考】

#### Scenario: 三支编号齐全

- **WHEN** 读者按编号检索规约，依次查 `A6-4`、`P5-4`、`B4`
- **THEN** 三支都能命中：`A` 段为阿里基线、`P` 段为本项目铁律、`B` 段为技术选型边界；编号体系说明与正文实际使用的编号一致，不存在"文档用了某支编号却未在编号体系里声明"的情况

#### Scenario: B 段可被引用为"不做"的依据

- **WHEN** 有人提议引入注册中心或第二套 RPC 框架
- **THEN** 评审结论可直接引用 `B1`（服务间调用只用 A2A 与 MCP），无需另建文档解释为何不做

### Requirement: 项目条款须锚定可核对的代码事实

凡描述本项目技术栈、包结构、既有约定的条款，SHALL 在条款后给出可核对出处（模块/文件路径、配置项或实测命令）。规约 MUST NOT 写入与当前代码事实冲突的规则；对不适用的历史技术约束（Java/Lombok/Maven/Spring 相关）MUST 明确标注“已随 Java 实现移除”，不得与现行 Python 约束混写。

#### Scenario: 栈事实有出处

- **WHEN** 读者读到“模型调用必须经统一 model gateway”
- **THEN** 条款给出可核对依据（如 `pyagent/runtime/model_gateway.py`、`pyproject.toml` 依赖版本），并说明对应约束在 Python 工程中的落点

#### Scenario: 依赖引入状态随事实更新

- **WHEN** 依赖或入口从 Java/Maven 迁移为 Python/uv（或反向变化）
- **THEN** 描述该状态的规约、README 与协作配置 MUST 在同一次变更内同步，MUST NOT 保留“执行 `mvn`”“见父 `pom.xml`”之类过期结论

#### Scenario: 不照搬不存在的技术

- **WHEN** 从 Java 版或其他项目迁入 Lombok、Maven 坐标、SLF4J MDC、`serialVersionUID` 等约束
- **THEN** 该条不得以【强制】形式出现在 Python 规约，须替换为本项目等价约束（如显式构造、contextvars、Pydantic 模型）或明确标注“不适用”

#### Scenario: 允许项不被误当禁用

- **WHEN** 评审人看到 Python 代码使用标准库 `logging` 或显式构造函数
- **THEN** 不得以“必须使用 Lombok `@Slf4j`/`@RequiredArgsConstructor`”为由判为阻断；只按现行 Python 约束检查 trace 传播、依赖方向与可测试性

### Requirement: 评审结论按编号分类输出

依据本规约执行代码评审时，输出 SHALL 分为**阻断项**（违反【强制】）、**建议项**（违反【推荐】/【参考】）、**项目约定项**（模块边界、信封、守门、授权等 `P` 系列偏离）三段，每项 MUST 带 `文件:行号`、条款编号与修复方向。无问题时 MUST 明确说明"无阻断项"，MUST NOT 虚构问题凑数。

#### Scenario: 阻断项格式

- **WHEN** 某 Controller 自行 `try-catch` 后手工拼装响应体并吞掉异常
- **THEN** 输出阻断项：`XxxController.java:42`、违反 `A6-3`（业务异常交统一处理器，禁止吞异常）、建议改为抛 `BizException`

#### Scenario: 通过即通过

- **WHEN** 被评审改动未违反任何【强制】条款
- **THEN** 输出"评审通过，无阻断项"，可附建议项，但不得为凑满篇幅编造违规

### Requirement: 冲突以代码为准并留痕

当条款与现有实现冲突时，SHALL 以代码实测事实为准：在本次评审或变更中登记"条款待修订"，MUST NOT 以条款名义要求把可运行实现改回文档描述。同一类问题被纠正两次后，MUST 固化一条新条款或修订既有条款，并记录触发场景。

#### Scenario: 文档滞后不反推代码

- **WHEN** 条款称"服务间调用统一走 Feign"，而实现为 A2A JSON-RPC
- **THEN** 以实现为准登记条款修订，不在代码里补一层 Feign

#### Scenario: 重复踩坑升级为条款

- **WHEN** "日志里打印了请求正文"在同一季度被纠正两次
- **THEN** 规约新增一条【强制】条款并在变更日志中记录触发原因

### Requirement: 唯一源且入口可达

规约正文 SHALL 只存在于一个位置（`.claude/skills/dev-standards/SKILL.md`）。其他文档（`CLAUDE.md`、`ARCHITECTURE.md`、任务卡）MUST 只引用不复制正文；从 `.claude/CLAUDE.md` MUST 一步可达该文件；该文件 MUST 被版本库跟踪（`.gitignore` 需显式放行）。

#### Scenario: 入口可达

- **WHEN** 新成员或 AI 工具打开 `.claude/CLAUDE.md`
- **THEN** 其中有一行指向 `dev-standards/SKILL.md`，按其路径可直接打开规约正文

#### Scenario: 不产生第二份正文

- **WHEN** 需要让 `docs/ARCHITECTURE.md` 的读者知道开发约束
- **THEN** 该文档写"开发约束见 `.claude/skills/dev-standards/SKILL.md`"，不粘贴条款清单

#### Scenario: 文件不被忽略

- **WHEN** 在仓库根执行 `git check-ignore -q .claude/skills/dev-standards/SKILL.md`
- **THEN** 命令退出码为 1（未被忽略），且 `git status` 可见该文件为新增或已跟踪

### Requirement: 版本、生效日期与变更日志

规约文件 SHALL 在头部声明版本号（语义化）、生效日期、维护人与变更日志；任何条款的增、删、改 MUST 提升版本号并在变更日志追加一条（日期 + 变更点 + 触发原因）。MUST NOT 静默修改条款措辞。

#### Scenario: 条款变更可追溯

- **WHEN** 将 `P4-2` 的业务码范围从 `1001–1010` 扩到 `1001–1012`
- **THEN** 版本号递增且变更日志新增一条说明范围扩大与原因（Graph 流程视图新增 1011/1012）

#### Scenario: 版本与内容一致

- **WHEN** 打开文件头部
- **THEN** 可见版本、生效日期、维护人三项齐全，且变更日志最新条目日期不晚于文件最后修改所对应的变更

### Requirement: 边界不与在飞能力重复定义

规约 SHALL 只定义"怎么写"，MUST NOT 定义某项能力"要做什么"——日志打点范围、接口行为、错误码语义的变更仍由其对应的 OpenSpec 能力规格负责。规约引用这些能力时 MUST 以"见对应规格"方式指向，不复制其要求。

#### Scenario: 日志范围不越界

- **WHEN** 规约涉及"哪些业务节点要打日志"
- **THEN** 规约只写写法约束（占位符、`traceId`、禁打印正文），并指向 `ops-observability` 规格，不在此列出节点清单

#### Scenario: 错误码语义归规格

- **WHEN** 新增一个业务错误码
- **THEN** 语义与触发条件写入对应能力规格，规约只在 `P4` 说明"码值范围与信封字段"这一写法约束

### Requirement: Python 依赖装配与显式构造

Python 组件 SHALL 通过构造函数显式声明必需协作者，或通过 FastAPI `Depends` 提供请求级依赖；MUST NOT 在业务方法内部隐式创建可替换的网关、存储、数据库 Session 或 HTTP 客户端。配置标量、无状态工具和确有必要的工厂可在组合根（`main.py`/`state.py`）创建；测试 SHALL 能替换模型、存储与 RDMP 服务而不修改全局单例源码。

#### Scenario: 运行时依赖可替换

- **WHEN** 单元测试需要用 mock model gateway 替代真实模型
- **THEN** 可通过构造参数或 FastAPI dependency override 注入，不发起真实网络请求

#### Scenario: 组合根之外创建协作者

- **WHEN** 评审发现 service 方法内部每次调用都新建数据库引擎或模型客户端
- **THEN** 判为违反，要求将生命周期收敛到组合根或依赖提供函数

### Requirement: Python 导入与类型注解规范

Python 源码 SHALL 使用模块路径导入和清晰的类型注解；导入顺序由 ruff/isort 规则检查，MUST NOT 使用通配符导入（`from x import *`），MUST NOT 形成循环导入。公开函数与跨模块服务方法 MUST 标注参数和返回类型；协议/信封模型 MUST 使用 Pydantic，数据库实体 MUST 使用 SQLAlchemy 模型。

#### Scenario: 静态检查

- **WHEN** 执行 `ruff check pyagent tests`
- **THEN** 不存在未使用导入、未定义名称或通配符导入；新增代码满足 `pyproject.toml` 中的行宽与 Python 版本目标

#### Scenario: 循环导入

- **WHEN** 新增 import 导致 `pyagent.main` 无法启动或测试收集失败
- **THEN** 判为违反，需通过调整依赖方向或抽取中性模块消除，不得以运行时动态 import 长期绕过

### Requirement: Python 包分层与依赖方向

`pyagent/` SHALL 保持单向依赖：`gateway` 只做入口路由、限流与横切处理；`runtime`、`graph`、`interop` 可调用 `rdmp`/`session` 的公开服务接口；`rdmp` 与 `session` MUST NOT 反向依赖 `runtime`/`graph`；`errors.py`、`tracing.py`、`config.py`、`tool_registry.py` 等基础模块 MUST NOT  import 业务子包。跨域调用 SHALL 通过 service 函数或协议接口，不得直接访问另一域的 SQLAlchemy Session 内部状态。

#### Scenario: RDMP 不依赖对话运行时

- **WHEN** 检查 `pyagent/rdmp/` 的导入
- **THEN** 不存在对 `pyagent.runtime`、`pyagent.graph` 或 `pyagent.interop` 的导入

#### Scenario: 工作流复用领域服务

- **WHEN** `graph` 需要创建或推进需求
- **THEN** 调用 `rdmp` 暴露的服务方法并复用其状态机、错误码与历史记录，不复制 SQL 或状态迁移逻辑

### Requirement: Python 共享件归属

被两个及以上子包使用的无业务语义能力 SHALL 放在 `pyagent/` 顶层中性模块或专门的基础包；只被单一域使用的实现 SHALL 留在该域。需求、审批、字典、会话等业务语义 MUST NOT 放入 `errors.py`、`tracing.py` 等基础模块，也不得在多个子包复制同形工具函数。

#### Scenario: 新增跨域工具

- **WHEN** 同一脱敏、时钟或序列化函数被 `runtime` 与 `interop` 同时使用
- **THEN** 归入中性基础模块并由两处导入，不保留两份实现

#### Scenario: 单域私有实现

- **WHEN** 某辅助函数仅被 `graph/viewer.py` 使用
- **THEN** 留在 `graph` 包内，不因“以后可能复用”提前提升为全局模块

### Requirement: Pydantic 模型与持久化实体分离

HTTP 请求、响应、分页与协议事件模型 SHALL 使用 Pydantic 定义，并放在对应域的路由/schema 模块；SQLAlchemy 实体 SHALL 集中在 `pyagent/rdmp/models.py` 等持久化模块。Pydantic 请求模型 MUST NOT 直接继承 ORM 实体；ORM 到响应模型的转换 SHALL 在 service 或显式装配函数中完成，避免把数据库内部字段意外暴露到协议面。

#### Scenario: 新增 HTTP 接口

- **WHEN** 为 RDMP 或 graph 新增请求/响应结构
- **THEN** 使用独立 Pydantic 模型声明校验与字段，路由函数不直接返回未过滤的 ORM 实例

#### Scenario: 协议字段不含内部列

- **WHEN** 响应模型未声明某内部字段
- **THEN** 即使 ORM 实体包含该列，响应也不输出该字段

### Requirement: Python 响应信封与链路上下文单一实现

统一响应信封 `{code, message, data, traceId}`、分页结构与错误码 SHALL 由 `pyagent/errors.py` 等单一基础实现提供，各路由 MUST 复用，不得复制同形结构。`trace_id` SHALL 通过 `pyagent/tracing.py` 的 contextvars 在请求、异步任务、A2A 委托和日志间传播；缺失时入口生成，请求结束清理，日志过滤器输出非空 `trace_id`。

#### Scenario: 路由返回统一信封

- **WHEN** 任一路由返回业务成功或业务错误
- **THEN** 使用统一信封构造函数与稳定错误码，不手工拼接另一套字段名

#### Scenario: 异步任务保留 trace

- **WHEN** 请求内触发异步 A2A 轮询或 LangGraph 节点执行
- **THEN** 日志与下游请求仍携带同一 `trace_id`，任务结束后上下文不泄漏到下一请求

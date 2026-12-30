# Spec Delta

## MODIFIED Requirements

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

## REMOVED Requirements

### Requirement: 构造器注入由 Lombok 生成

**Reason**: Java/Spring 实现（含 Lombok `@RequiredArgsConstructor`）已从仓库删除，Python 工程无 Lombok 与注解式构造器。

**Migration**: 由新增需求“Python 依赖装配与显式构造”替代；FastAPI 依赖通过 `Depends` 或显式构造函数装配，规则落到 `pyagent/` 包内。

### Requirement: 类型引用一律经 import 引入

**Reason**: 该要求针对 Java 全限定类名、import 顺序与 Java 泛型类型位置，语言前提已消失。

**Migration**: 由“Python 导入与类型注解规范”替代（ruff/isort 检查、模块路径导入、禁止循环导入）。

### Requirement: 同名冲突例外须留痕登记

**Reason**: 该例外机制针对 Java 同名类全限定名冲突与 `Class.forName` 绕行；Python 以模块限定名（`pkg.mod.Name`）为常规写法，不存在同等风险。

**Migration**: 同名符号冲突时使用 `import ... as ...` 别名并在代码评审说明；不再维护 Java 例外清单。

### Requirement: 模块分层与依赖方向固定

**Reason**: 约束对象是 `common/core/gateway/rdmp` 等 Maven 模块与 `com.nxch` 坐标，这些模块已整体删除。

**Migration**: 由“Python 包分层与依赖方向”替代，约束 `pyagent/` 内 `gateway → runtime/graph → rdmp/session → 基础件` 的单向依赖。

### Requirement: 共享件准入与归属

**Reason**: 该条以 Maven `common` 模块为唯一共享件落点；Python 工程为单包 `pyagent/`，共享件归属规则需按包结构重写。

**Migration**: 由“Python 共享件归属”替代：跨域横切件归入 `pyagent/` 顶层基础模块（`errors.py`/`tracing.py`/`tool_registry.py` 等），业务语义留在对应子包。

### Requirement: 前后端交互类型集中于模块 dto 包

**Reason**: Java `dto` 包与“禁止引用实体/Mapper”的包级约束随 Java 模块删除而失效。

**Migration**: 由“Pydantic 模型与持久化实体分离”替代：HTTP 入参/出参用 Pydantic 模型，SQLAlchemy 实体仅在 `rdmp/models.py`，转换在 service/router 装配点。

### Requirement: 响应信封与链路上下文单一实现

**Reason**: 原条款绑定 Java `common` 模块与 SLF4J MDC/logback 配置；Java 实现删除后需指定 Python 单一实现位置。

**Migration**: 由“Python 响应信封与链路上下文单一实现”替代：信封与错误码在 `pyagent/errors.py`，trace 上下文在 `pyagent/tracing.py`（contextvars + 日志 filter）。

## ADDED Requirements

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


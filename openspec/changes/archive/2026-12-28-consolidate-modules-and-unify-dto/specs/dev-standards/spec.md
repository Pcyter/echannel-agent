# Spec Delta

## ADDED Requirements

### Requirement: 模块分层与依赖方向固定

本项目 Maven 模块 SHALL 固定为 `common` → `core` → 服务三层单向依赖：`common` 为无业务语义的叶子，MUST NOT 依赖任何本项目模块；`core` SHALL 只依赖 `common`；业务服务 MUST 只依赖 `common`，需要 Agent 能力时方可追加 `core`；`gateway`、`rdmp` MUST NOT 依赖 `core`，MUST NOT 为减少模块数而要求业务服务反向依赖 `core`。

#### Scenario: 业务服务需要共享件

- **WHEN** `gateway` 或 `rdmp` 需要一个被多个服务共用的横切件（配置资源、日志脱敏、统一信封、链路上下文）
- **THEN** 该件 MUST 落在 `common`，两个模块只依赖 `common`；不得以"减少模块数"为由让它们改为依赖 `core`

#### Scenario: 依赖方向检查

- **WHEN** 按本条复核模块依赖
- **THEN** `common` 的依赖清单不含任何 `com.nxch:echannel-agent-*` 坐标；`core` 只含 `common`；`app`/`graph`/`runtime` 只含 `common` 与 `core`；`gateway`/`rdmp` 只含 `common`；任一处出现反向或循环依赖即判违反

#### Scenario: 能力实现并入核心后仍守边界

- **WHEN** 把模型适配、内置工具等能力实现并入 `core`
- **THEN** 只允许改变包路径与构建坐标，MUST NOT 借此让 `core` 依赖任何业务服务，也 MUST NOT 把业务领域语义（需求单、字典项、审批人等业务字段）带进 `core`

### Requirement: 共享件准入与归属

被两个及以上服务共用的横切件 SHALL 放入 `common`，且 `common` MUST NOT 承载业务语义。满足"无业务语义 + 至少两个服务共用"的件 MUST 进 `common`；只被单个服务使用的件 MUST 留在该服务；MUST NOT 再新建与 `common` 并列的共享模块来承载同类内容。

#### Scenario: 新增通用能力

- **WHEN** 新增一个无业务语义、且被 `app` 与 `runtime` 同时需要的类型或资源
- **THEN** 放入 `common` 对应包或 `config/` 资源目录，并在条款后登记出处；不得在 `core` 与 `common` 各留一份

#### Scenario: 只被一个服务使用

- **WHEN** 某类型仅被 `rdmp` 使用
- **THEN** 留在 `echannel-agent-rdmp`；不得因"以后可能复用"提前上移 `common`

#### Scenario: common 不得成为业务垃圾桶

- **WHEN** 有人提议把需求、审批、字典等业务模型放入 `common`
- **THEN** 判为违反：`common` 只承载配置资源、日志脱敏、响应信封、分页、链路上下文等横切件

### Requirement: 前后端交互类型集中于模块 dto 包

每个对外提供 HTTP 接口的模块 SHALL 把请求体、响应体、视图与查询对象集中定义在 `<module>.dto` 包，MUST NOT 内嵌在控制器内部类里，MUST NOT 混放在 service、workflow 等业务包。`dto` 包 MUST NOT 依赖持久层实体或 Mapper；实体到视图的转换 MUST 放在 `dto` 包之外的装配点。

#### Scenario: 新增或修改接口

- **WHEN** 为某模块新增/修改一个 HTTP 接口的入参或出参类型
- **THEN** 类型定义在 `<module>.dto` 包内、文件名体现用途（如 `RequirementDtos`），控制器只引用不内嵌

#### Scenario: 视图对象混入业务包

- **WHEN** 复核发现响应视图类或查询对象类位于 `service`、`workflow` 等业务包（如流程视图的响应体与查询对象）
- **THEN** 判为违反，要求迁入 `dto` 包，调用点同步 import

#### Scenario: dto 引用了实体

- **WHEN** `dto` 包内的类型 import 了实体类或 Mapper，或在其中提供"实体转视图"的静态工厂
- **THEN** 判为违反：转换逻辑迁至 `dto` 包外的装配点，`dto` 只声明字段与校验注解

### Requirement: 响应信封与链路上下文单一实现

统一响应信封（`{code, message, data, traceId}`）、分页结果与链路上下文 SHALL 在 `common` 只有一份实现，各服务 MUST 引用该实现，MUST NOT 复制同形类型。`traceId` 取值 MUST 同时写入日志 MDC，保证 `[%X{traceId}]` 日志占位符在全部服务可用。

#### Scenario: 服务需要返回统一信封

- **WHEN** 任一服务要返回 `{code, message, data, traceId}` 或分页结果
- **THEN** 引用 `common` 的单一实现；不得在服务内新增同名字段结构的副本

#### Scenario: 链路上下文融合

- **WHEN** 多个服务原本各自维护链路上下文（一处只写 ThreadLocal、一处额外写 MDC）
- **THEN** 融合后的唯一实现 MUST 保留 MDC 写入，且启动后任一服务日志行仍能输出非空 `[traceId]`；只保留 ThreadLocal 行为不写 MDC 判为违反

#### Scenario: 配置文本里的类名同步

- **WHEN** 承载日志脱敏的类更换包路径
- **THEN** 引用它的 logback `conversionRule`/`class` 字符串 MUST 在同一变更内同步，并实测 `%mask` 仍能脱敏（不得退化为字面量输出）

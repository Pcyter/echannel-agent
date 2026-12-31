# Spec Delta

## ADDED Requirements

### Requirement: 规约示例与单体口径同步

规约正文（`.claude/skills/dev-standards/SKILL.md`）中的技术选型边界与示例 SHALL 与单体实现一致：删除或改写引用已退役的 Maven 子模块、`gateway`、`A2aProtocol`、服务间 A2A/MCP 调用及父 pom 依赖管理的条款与示例；版本与变更日志 MUST 在同一次变更内递增并记录该触发原因。

#### Scenario: 评审引用 B 段边界

- **WHEN** 评审人引用 `B1` 说明内部调用方式
- **THEN** 条款内容为「单体进程内业务域直接调用，跨进程仅走受控 HTTP」，不再出现「服务间调用只用 A2A 与 MCP」

#### Scenario: 示例与代码事实一致

- **WHEN** 读者按规约示例检索类名或路径
- **THEN** 示例中的类型、配置文件与条款出处在当前单模块代码库中均可核对，无指向已删除模块的过期表述

## MODIFIED Requirements

### Requirement: 模块分层与依赖方向固定

后端 SHALL 为单一 Maven 模块，包结构 SHALL 保持 `com.nxch.agent.common`（无业务语义叶子）→ `com.nxch.agent.core`（契约与能力实现）→ `com.nxch.agent.{app,rdmp,graph,runtime}`（业务域）的单向依赖方向：`common` MUST NOT 依赖任何业务域或 `core`；`core` SHALL 只依赖 `common`；业务域之间 SHALL 通过显式受控服务接口协作，MUST NOT 形成循环包依赖；MUST NOT 为隔离边界再新建并列的 Maven 子模块。

#### Scenario: 业务服务需要共享件

- **WHEN** 任一业务域需要一个被多个域共用的横切件（配置资源、日志脱敏、统一信封、链路上下文）
- **THEN** 该件 MUST 落在 `com.nxch.agent.common`，不得在多个业务域各留一份或新建共享 Maven 模块

#### Scenario: 依赖方向检查

- **WHEN** 按本条复核源码 import 与包依赖
- **THEN** `com.nxch.agent.common` 不 import `core` 或任何业务域；`com.nxch.agent.core` 只 import `common`；业务域之间无循环 import；根 `pom.xml` 不含 `<modules>` 与内部 `com.nxch:echannel-agent-*` 坐标

#### Scenario: 能力实现并入核心后仍守边界

- **WHEN** 维护模型适配、内置工具等能力实现
- **THEN** 只允许其位于 `com.nxch.agent.core.*`，MUST NOT 让 `core` 依赖任何业务域，也 MUST NOT 把业务领域语义（需求单、字典项、审批人等业务字段）带进 `core`

### Requirement: 共享件准入与归属

被两个及以上业务域共用的横切件 SHALL 放入 `com.nxch.agent.common`，且 `common` MUST NOT 承载业务语义。满足"无业务语义 + 至少两个业务域共用"的件 MUST 进 `common`；只被单个业务域使用的件 MUST 留在该业务域包下；MUST NOT 再新建与 `common` 并列的共享模块或共享根包来承载同类内容。

#### Scenario: 新增通用能力

- **WHEN** 新增一个无业务语义、且被 `app` 与 `runtime` 同时需要的类型或资源
- **THEN** 放入 `com.nxch.agent.common` 对应包或根 `src/main/resources/config/` 目录，并在条款后登记出处；不得在 `core` 与 `common` 各留一份

#### Scenario: 只被一个服务使用

- **WHEN** 某类型仅被 `rdmp` 使用
- **THEN** 留在 `com.nxch.agent.rdmp.*`；不得因"以后可能复用"提前上移 `common`

#### Scenario: common 不得成为业务垃圾桶

- **WHEN** 有人提议把需求、审批、字典等业务模型放入 `common`
- **THEN** 判为违反：`common` 只承载配置资源、日志脱敏、响应信封、分页、链路上下文等横切件

### Requirement: 前后端交互类型集中于模块 dto 包

每个对外提供 HTTP 接口的业务域 SHALL 把请求体、响应体、视图与查询对象集中定义在 `com.nxch.agent.<domain>.dto` 包，MUST NOT 内嵌在控制器内部类里，MUST NOT 混放在 service、workflow 等业务包。`dto` 包 MUST NOT 依赖持久层实体或 Mapper；实体到视图的转换 MUST 放在 `dto` 包之外的装配点。

#### Scenario: 新增或修改接口

- **WHEN** 为某个业务域新增/修改一个 HTTP 接口的入参或出参类型
- **THEN** 类型定义在 `com.nxch.agent.<domain>.dto` 包内、文件名体现用途（如 `RequirementDtos`），控制器只引用不内嵌

#### Scenario: 视图对象混入业务包

- **WHEN** 复核发现响应视图类或查询对象类位于 `service`、`workflow` 等业务包（如流程视图的响应体与查询对象）
- **THEN** 判为违反，要求迁入该业务域 `dto` 包，调用点同步 import

#### Scenario: dto 引用了实体

- **WHEN** `dto` 包内的类型 import 了实体类或 Mapper，或在其中提供"实体转视图"的静态工厂
- **THEN** 判为违反：转换逻辑迁至 `dto` 包外的装配点，`dto` 只声明字段与校验注解

### Requirement: 响应信封与链路上下文单一实现

统一响应信封（`{code, message, data, traceId}`）、分页结果与链路上下文 SHALL 在 `com.nxch.agent.common` 只有一份实现，所有业务域 MUST 引用该实现，MUST NOT 复制同形类型。`traceId` 取值 MUST 同时写入日志 MDC，保证 `[%X{traceId}]` 日志占位符在全部日志可用；`%mask` 脱敏 converter 与 `TraceIdFilter` SHALL 各有且仅有一份注册。

#### Scenario: 服务需要返回统一信封

- **WHEN** 任一业务域要返回 `{code, message, data, traceId}` 或分页结果
- **THEN** 引用 `com.nxch.agent.common` 的单一实现；不得在业务域内新增同名字段结构的副本

#### Scenario: 链路上下文融合

- **WHEN** 多个业务域原本各自维护链路上下文（一处只写 ThreadLocal、一处额外写 MDC）
- **THEN** 融合后的唯一实现 MUST 保留 MDC 写入，且启动后任一日志行仍能输出非空 `[traceId]`；只保留 ThreadLocal 行为不写 MDC 判为违反

#### Scenario: 配置文本里的类名同步

- **WHEN** 承载日志脱敏的类更换包路径
- **THEN** 唯一 `logback-spring.xml` / `config/logback-common.xml` 中引用它的 `conversionRule`/`class` 字符串 MUST 在同一变更内同步，并实测 `%mask` 仍能脱敏（不得退化为字面量输出）

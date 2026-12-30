# Spec Delta

## MODIFIED Requirements

### Requirement: 模块分层与依赖方向固定

本项目 Maven 模块 SHALL 保持 `common` → `core` → 服务三层单向依赖：`common` 为无业务语义的叶子，MUST NOT 依赖任何本项目模块；`core` SHALL 只依赖 `common`；业务服务 MUST 只依赖 `common`，需要 Agent 能力时方可追加 `core`；`gateway`、`rdmp` MUST NOT 依赖 `core`。模块化单体形态下，`app` 作为唯一聚合组装根，MAY 依赖 `runtime`、`graph`、`rdmp`、`gateway` 等服务模块及其 `common`/`core` 依赖；其他服务之间 MUST NOT 互相依赖，跨服务进程内调用 SHALL 经调用方模块声明的端口接口解耦并由 `app` 装配进程内实现。

#### Scenario: 业务服务需要共享件

- **WHEN** `gateway` 或 `rdmp` 需要一个被多个服务共用的横切件（配置资源、日志脱敏、统一信封、链路上下文）
- **THEN** 该件 MUST 落在 `common`，两个模块只依赖 `common`；不得以"减少模块数"为由让它们改为依赖 `core`

#### Scenario: 依赖方向检查

- **WHEN** 按本条复核模块依赖
- **THEN** `common` 的依赖清单不含任何 `com.nxch:echannel-agent-*` 坐标；`core` 只含 `common`；`runtime`、`graph` 只含 `common` 与 `core`；`gateway`、`rdmp` 只含 `common`；仅 `app` 可额外依赖 `runtime`、`graph`、`rdmp`、`gateway` 作为单体聚合根；任一处出现服务间互相依赖、反向依赖或循环依赖即判违反

#### Scenario: 跨服务进程内调用经端口解耦

- **WHEN** `runtime` 或 `graph` 需要在单体内调用 RDMP 数据面，或 `graph` 需要调用问答运行时
- **THEN** 调用方 MUST 依赖调用方模块声明的端口接口，进程内实现由 `app` 装配；MUST NOT 通过直接依赖被调服务模块的类完成调用

#### Scenario: 能力实现并入核心后仍守边界

- **WHEN** 把模型适配、内置工具等能力实现并入 `core`
- **THEN** 只允许改变包路径与构建坐标，MUST NOT 借此让 `core` 依赖任何业务服务，也 MUST NOT 把业务领域语义（需求单、字典项、审批人等业务字段）带进 `core`

## ADDED Requirements

### Requirement: 单体装配不得依赖未解决的 Bean 与路径冲突

模块化单体在 `app` 中装配多个服务模块时，SHALL 显式处理跨模块冲突：保留各模块独立启动入口但 MUST 在单体扫描中排除；同名配置类、同名 Bean（如多个全局异常处理器）与同路径 HTTP 映射 MUST 在装配前重命名、合并或按前缀隔离；单体不得靠复制业务实现或关闭组件扫描来规避冲突。

#### Scenario: 同名 Bean 显式隔离

- **WHEN** 两个模块各自存在简单类名相同的 Bean（例如 `GlobalExceptionHandler`）
- **THEN** 单体启动前通过显式 Bean 名称、合并或隔离处理，应用上下文启动成功且两类异常处理语义各自保留

#### Scenario: 同路径端点按前缀隔离

- **WHEN** 问答运行时与需求工作流各自暴露 `/a2a` 与 `/.well-known/agent-card.json`
- **THEN** 单体中两者映射到互不冲突的模块前缀路径，经旧前缀统一入口对外可达，不出现同一路径双注册

#### Scenario: 独立启动入口不参与单体扫描

- **WHEN** 单体扫描 `com.nxch.agent` 包启动应用
- **THEN** 其他服务的独立启动类（带 `@SpringBootApplication`）被排除，不产生重复自动配置或重复组件扫描

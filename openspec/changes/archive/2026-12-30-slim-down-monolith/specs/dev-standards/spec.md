# Spec Delta

## MODIFIED Requirements

### Requirement: 单体装配不得依赖未解决的 Bean 与路径冲突

模块化单体在 `app` 中装配多个服务模块时，SHALL 显式处理跨模块冲突：服务模块 MUST 为不含独立启动入口的普通 jar，由 `app` 统一扫描装配；同名配置类、同名 Bean（如多个全局异常处理器）与同路径 HTTP 映射 MUST 在装配前重命名、合并或按前缀隔离；单体不得靠复制业务实现或关闭组件扫描来规避冲突。

#### Scenario: 同名 Bean 显式隔离

- **WHEN** 两个模块各自存在简单类名相同的 Bean（例如 `GlobalExceptionHandler`）
- **THEN** 单体启动前通过显式 Bean 名称、合并或隔离处理，应用上下文启动成功且两类异常处理语义各自保留

#### Scenario: 同路径端点按前缀隔离

- **WHEN** 问答运行时与需求工作流各自暴露 `/a2a` 与 `/.well-known/agent-card.json`
- **THEN** 单体中两者映射到互不冲突的模块前缀路径，经旧前缀统一入口对外可达，不出现同一路径双注册

#### Scenario: 独立启动入口不参与单体扫描

- **WHEN** 单体扫描 `com.nxch.agent` 包启动应用并检索各服务模块源码
- **THEN** 仅 `echannel-agent-app` 存在 `@SpringBootApplication` 组装入口，服务模块为普通 jar，不产生重复自动配置或重复组件扫描

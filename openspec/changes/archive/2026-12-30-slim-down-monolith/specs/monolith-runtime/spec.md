# Spec Delta

## MODIFIED Requirements

### Requirement: 模块化单体装配与冲突隔离

单体 SHALL 保留现有 Maven 模块划分与包结构；服务模块 MUST 为不含启动类的普通 jar 库，由 `echannel-agent-app` 以 `com.nxch.agent` 基础包统一组件扫描与配置属性扫描完成装配；同名配置类、同名 Bean（如多个全局异常处理器）与同路径 HTTP 映射 MUST 在装配前重命名、合并或按前缀隔离；单体不得靠复制业务实现或关闭组件扫描来规避冲突。仓库不再提供独立启动入口、独立可执行包或独立部署开关（`agent.*.standalone`、`agent.monolith.inprocess`），HTTP 客户端实现仅作为不注册 Spring Bean 的库类保留。

#### Scenario: 单进程启动无 Bean 冲突

- **WHEN** 启动唯一可执行包
- **THEN** 应用上下文不存在同名 Bean 注册冲突、缺失 Bean 或重复自动配置导致的启动失败，全部模块能力可用

#### Scenario: 同路径端点按前缀隔离

- **WHEN** 问答运行时与需求工作流各自暴露 `/a2a` 与 `/.well-known/agent-card.json`
- **THEN** 单体中两者映射到互不冲突的模块前缀路径，经旧前缀统一入口对外可达，不出现同一路径双注册

#### Scenario: 独立启动回退仍可用

- **WHEN** 检索全部后端源码、pom 与应用配置，尝试寻找独立启动入口或 `agent.*.standalone` / `agent.monolith.inprocess` 开关
- **THEN** 不存在其他 `@SpringBootApplication` 类、`*-exec` 打包配置、standalone/inprocess 配置键及对应条件装配，也不存在默认装配的 HTTP 回退客户端 Bean；该回退能力已在 `slim v1.1` 移除

#### Scenario: 演示脚本默认单进程

- **WHEN** 执行 `scripts/demo-up.ps1` 或 `scripts/demo-up.sh` 的默认启动
- **THEN** 仅拉起一个后端单进程（默认 8080）与可选前端，不启动多个后端进程

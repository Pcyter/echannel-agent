# monolith-runtime Specification

## Purpose

定义模块化单体的运行契约：全部后端能力以单个 Spring Boot 进程与单个可执行包提供，既有 HTTP 前缀与协议端点继续可达，模块间改为进程内调用，同时保留装配去冲突与独立启动回退边界，并在 README 以 `monolith v1.0` 发布版本说明。

## Requirements

### Requirement: 单进程单可执行包运行

系统 SHALL 以单个 Spring Boot 进程运行全部后端能力，并由唯一可执行包 `echannel-agent-app/target/echannel-agent.jar` 提供全部 HTTP 能力；默认监听 `8080`，支持以 `--server.port` 覆盖端口，并保持既有 `local` / `newland` / `agnes` / `prod` profile 的模型通道与会话语义。

#### Scenario: 默认端口启动单进程

- **WHEN** 以 `local` profile 启动唯一可执行包且未覆盖端口
- **THEN** 仅存在一个监听 `8080` 的后端进程，`GET /actuator/health` 返回 UP，其他原独立服务端口（8081、8082、8084、8085）无后端监听

#### Scenario: 覆盖端口

- **WHEN** 以 `--server.port=18080` 启动唯一可执行包
- **THEN** 全部能力仅在 `18080` 可达，启动报告中端口为 `18080`

#### Scenario: profile 语义保持

- **WHEN** 以 `local` 或 `newland` profile 启动单进程
- **THEN** 模型提供方分别解析为 `mock` 或 `newland`，配置优先级单一，不存在多份根配置互相覆盖

### Requirement: 旧前缀统一入口与进程内分发

单体 SHALL 在入口端口接受 `/api/agent/**`、`/api/rdmp/**`、`/api/graph/**`、`/api/runtime/**` 四类前缀，剥离两段前缀后在进程内分发到对应能力；请求头 `X-User-Id`、`X-Trace-Id` 等继续透传，未匹配任何前缀的 `/api/**` 返回 404。

#### Scenario: 四类前缀均可达

- **WHEN** 客户端分别请求 `/api/agent/api/v1/chat`、`/api/rdmp/api/v1/requirements`、`/api/graph/api/v1/workflows/debug/diagram?type=mermaid`、`/api/runtime/agui`
- **THEN** 四类请求均进入单进程对应能力并返回与拆分形态一致的响应类型，不依赖任何独立服务端口

#### Scenario: 未知前缀返回 404

- **WHEN** 客户端请求 `GET /api/unknown/api/v1/x`
- **THEN** 响应为 404，且日志出现一条 `gateway.route.miss`，不产生 `gateway.route`

#### Scenario: 身份与追踪头贯通

- **WHEN** 客户端携带 `X-User-Id: web-console` 与 `X-Trace-Id: t-1` 请求 `/api/rdmp/api/v1/requirements`
- **THEN** 单体内部业务日志与响应头继续使用同一 `traceId`，操作人记录为 `web-console`

### Requirement: 模块间进程内调用

单体内模块间依赖（对话工具访问 RDMP、工作流工具访问 RDMP、工作流分析委托访问问答运行时、A2A 运行时模式）SHALL 以进程内调用完成，不依赖本地回环 HTTP 或独立进程端口；调用 SHALL 保持既有业务错误码、写授权默认拒绝与失败可读语义。

#### Scenario: 对话写入不依赖独立 RDMP 进程

- **WHEN** 单进程以 `local` 启动且系统中不存在监听 8084 的进程，用户经 `/api/agent/**` 执行被授权的需求创建
- **THEN** 创建成功并写入同一 MySQL 库，不出现连接 8084 失败

#### Scenario: 工作流分析委托不依赖独立运行时进程

- **WHEN** 单进程启动且不存在监听 8082 的进程，提交需求触发审批工作流分析阶段
- **THEN** 需求分析仍能产出结构化结论并推进到人工中断点，不出现不可达失败

#### Scenario: 进程内调用保持授权与错误语义

- **WHEN** 单进程中工作流请求未授权的写工具或 RDMP 返回业务错误
- **THEN** 仍按既有错误码与默认拒绝口径返回可读中文，不产生业务写入

### Requirement: 单进程协议端点可达且路径不冲突

单进程内多个模块的 A2A 1.0、AG-UI 端点 SHALL 保持可达且路径互不冲突；对外统一经 `/api/runtime/**` 与 `/api/graph/**` 前缀访问，各 AgentCard 声明的端点地址 MUST 与经单体入口实际可达的地址一致。

#### Scenario: 运行时协议经旧前缀可达

- **WHEN** 客户端请求 `/api/runtime/.well-known/agent-card.json`、`/api/runtime/a2a` 或 `/api/runtime/agui`
- **THEN** 返回问答运行时的 AgentCard、A2A JSON-RPC 响应或 AG-UI 事件流，端点地址指向单体入口的运行时前缀

#### Scenario: 工作流协议经旧前缀可达

- **WHEN** 客户端请求 `/api/graph/.well-known/agent-card.json` 或 `/api/graph/a2a`
- **THEN** 返回需求工作流的 AgentCard 或 A2A JSON-RPC 响应，端点地址指向单体入口的工作流前缀

#### Scenario: 冲突直连路径不再同时占用

- **WHEN** 单进程启动后分别请求无前缀的 `/a2a` 与 `/.well-known/agent-card.json`
- **THEN** 不出现同一路径由两个模块同时注册导致启动失败或路由歧义，调用方按模块前缀访问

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

### Requirement: 部署与容器单进程化

演示脚本、冒烟脚本与容器镜像 SHALL 默认以单进程单端口形态运行：演示脚本启动单个后端进程，容器镜像暴露 `8080` 并运行唯一可执行包，前端仍独立构建与运行。

#### Scenario: 容器运行单体

- **WHEN** 构建并运行 `Dockerfile` 生成的镜像
- **THEN** 容器内仅运行一个后端进程并监听 `8080`，经 `8080` 的四类旧前缀与 `/actuator/health` 均可达

#### Scenario: 前端保持独立

- **WHEN** 以 `-WithWeb` 启动演示并打开 `http://localhost:5173`
- **THEN** 前端仍由 Vite 独立提供，并将 `/api` 代理到 `http://localhost:8080` 单进程

### Requirement: README 版本说明 monolith v1.0

`README.md` SHALL 在「版本说明」章节新增 `### monolith v1.0` 条目，按版本汇总本次单体化交付内容、运行与访问方式、兼容边界以及不包含项，并保留既有 `### graph-v1.0` 条目不变。

#### Scenario: 版本说明包含 monolith v1.0

- **WHEN** 阅读 `README.md` 的「版本说明」章节
- **THEN** 可定位 `### monolith v1.0` 条目，其中说明单进程单可执行包、旧前缀统一入口、模块间进程内调用、兼容边界与指向相关章节的索引，且不复制接口与配置细节

#### Scenario: 既有版本条目保留

- **WHEN** 检查 `README.md` 版本说明章节
- **THEN** 既有 `### graph-v1.0` 条目仍存在且内容未被删除或改变语义

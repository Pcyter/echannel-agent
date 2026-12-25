# Proposal

## Why

需求审批工作流的结构（节点、条件边、人工中断点）只存在于 `RequirementApprovalGraph` 的 Java 代码里，评审时只能读代码，排障时也无法快速回答「这条需求卡在哪一步」。原先计划的 Spring AI Alibaba Studio 方案已排除：该构件在 Maven Central 仅发布到 1.0.0.2（2025-06），2.1.x 线没有对应版本，而本项目已运行在 Spring Boot 4.2.1 + Spring AI 2.1.1 + spring-ai-alibaba 2.1.0.1 上，为调试页面降级整条 AI 栈不可接受。

graph-core 2.1.0.1 自带 `GraphRepresentation`（`PLANTUML` / `MERMAID` 两种文本）与 `getStateHistory`，具备自建只读查看能力的条件。同时，审批人和管理者不在 IDE 里，看图这件事必须发生在他们实际使用的控制台前端，而不是靠开发本地打印。

## What Changes

- 在 `echannel-agent-graph` 增加一组**只读**查看接口：流程图（Mermaid / PlantUML 文本）与指定流程实例的执行轨迹（基于 checkpoint 历史）。
- 接口返回统一信封 `{code, message, data, traceId}`，与网关和前端 `http()` 的既有契约一致；流程图内容作为 JSON 字段返回，不走 `text/plain`。
- 在 `echannel-agent-web` 新增「流程视图」页面：左侧渲染流程结构图，右侧按流程实例展示执行轨迹，点击某一步查看当时的完整状态快照。
- 在控制台顶栏增加「流程视图」文字按钮（与现有「字典维护」并列），作为该页面的入口；页面内提供可复制的流程实例链接。
- 明确只读边界：查看能力不触发流程推进、不写入 checkpoint、不修改需求数据。

## Capabilities

### New Capabilities

- `graph-workflow-viewer`: 需求审批工作流的只读查看能力——流程结构图的生成与获取、流程实例执行轨迹与状态快照的查询、以及在前端控制台中的页面呈现与入口。

### Modified Capabilities

无。既有 `graph-requirement-workflow` 描述的是流程如何推进，本次不改变任何流程行为、中断点位置或落库语义，只是新增对它的观察手段。

## Impact

- **代码**：`echannel-agent-graph` 新增只读 Controller 与轨迹查询逻辑；`echannel-agent-web` 新增一个视图组件、对应 API 模块，并修改 `App.vue` 的顶栏与视图切换。
- **接口**：新增只读端点，经网关 `/api/graph/**` 前缀转发，网关路由表无需变更。
- **依赖**：后端不新增依赖（复用 graph-core 既有能力）；前端需引入 Mermaid 渲染依赖，并保留离线降级路径，避免内网无法加载外部脚本时页面不可用。
- **安全**：查看端点暴露流程状态全文，需限定为只读、并纳入现有身份与 trace 透传口径；上线前需明确其可见范围，不得默认对公网开放。
- **不受影响**：既有需求提交、审批决策、落库与幂等行为；`graph-requirement-workflow` 的既有验收口径。

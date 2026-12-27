# Proposal

## Why

受控 MCP 工具面当前只有 `rdmp_requirement_search` 一个只读查询入口，且仅支持按标题关键词做模糊匹配（`like`），无法在调用方手里已经持有需求编号（`reqCode`）时直接定位到那条需求。需求分析/审批阶段经常需要"按编号查这条需求现在什么状态"，模糊标题搜索既不准也不便。补一个按需求编号精准查询的只读工具，让调用方能直接命中。

## What Changes

- 在 `RequirementWorkflowToolService` 新增只读工具 `rdmp_requirement_query_by_code`（常量 `TOOL_QUERY_BY_CODE`）：入参为需求编号 `reqCode`（精确匹配），返回该编号对应需求的只读详情（编号、标题、当前状态、版本号等），未命中时返回 0 条且零写入。
- 在 `RequirementWorkflowMcpTools` 暴露对应的 `@McpTool` 方法（只读，默认放行，仅需 `X-User-Id`/`X-Trace-Id` 身份，无需写授权），并在 `McpToolAuthorization.Registry` 注册该工具（`PERMISSION_READ_ONLY`）。
- 复用 `RequirementService` 已有的按 `reqCode` 精确匹配能力（`page(status, priority, type, keyword, reqCode, page, size)` 中 `reqCode` 为精确条件），不新增 SQL 路径。
- 工具清单从 3 个只读/写工具扩展到 4 个；`toolCatalog()` 快照自动包含新工具。
- 补齐工具服务与 MCP 协议层的只读精准查询测试（授权、未命中、命中返回、零写入）。

## Capabilities

### New Capabilities

无。

### Modified Capabilities

- `rdmp-dialogue-tool-calling`：在受控 MCP 工具目录里新增一个只读精准查询工具 `rdmp_requirement_query_by_code`。工具目录由"恰好 N 个"扩展为包含该编号精准查询入口；授权模型不变——该工具为 `READ_ONLY`，默认放行，写工具授权清单不受影响。既有"需求编码与数字标识统一解析后再执行"能力保持：精准查询是解析前的只读定位，命中后调用方仍可自行取得数字标识、状态与版本用于后续流转。

## Impact

- 代码：`echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/mcp/RequirementWorkflowToolService.java`（新常量 + 新方法 + 注册）、`echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/mcp/RequirementWorkflowMcpTools.java`（新增 `@McpTool` 方法）。
- 测试：`RequirementWorkflowToolServiceTest`（精准查询授权/命中/未命中/零写入）；按需补 `RequirementWorkflowMcpTools` 协议层冒烟。
- 对外契约：受控 MCP 工具目录新增一个只读入口；HTTP REST 层（`RequirementController`/`RequirementService`）不变，复用既有 `reqCode` 精确过滤。无破坏性变更。

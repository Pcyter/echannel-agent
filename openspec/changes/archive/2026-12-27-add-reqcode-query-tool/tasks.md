# Tasks

## 1. 服务层：只读精准查询方法

- [x] 1.1 在 `RequirementWorkflowToolService` 新增常量 `TOOL_QUERY_BY_CODE = "rdmp_requirement_query_by_code"`，并在构造器里向 `McpToolAuthorization.Registry` 注册该工具（`PERMISSION_READ_ONLY`，说明"按需求编号精准查询需求只读详情。只读。"）；验证：`registry().require(TOOL_QUERY_BY_CODE).isWrite()` 为 false，`registry().names()` 含该工具名
- [x] 1.2 实现 `queryByReqCode(String reqCode, String userId, String traceId)`：先 `registry.require(TOOL_QUERY_BY_CODE)` + `McpToolAuthorization.authorize(descriptor, Set.of(), userId, traceId)`（缺身份即抛 `ToolNotAuthorizedException`）；命中走 `requirementService.page(null, null, null, null, reqCode, 1, 1)` 的 `getRecords()`，命中返回 `{reqCode, title, status, version, found:true}`，未命中返回 `{reqCode: <入参>, found:false}`，两条路径均零写入并 `log.info` 打点 `traceId`；验证：单元测试覆盖命中、未命中、缺身份拒绝三条路径
- [x] 1.3 在 `RequirementWorkflowToolServiceTest` 补精准查询测试：命中返回详情且零写入（verify `commentMapper`/`create` 无交互）、未命中返回 `found:false`、缺身份抛 `ToolNotAuthorizedException` 且不触达 `requirementService`；验证：`mvn -q -pl echannel-agent-rdmp test -Dtest=RequirementWorkflowToolServiceTest` 通过

## 2. 协议层：MCP 工具暴露

- [x] 2.1 在 `RequirementWorkflowMcpTools` 新增 `@McpTool(name = TOOL_QUERY_BY_CODE, description = "按需求编号精准查询需求详情。只读，不产生写入。")` 方法，入参 `@McpToolParam(reqCode, 必填)`，方法体调 `service.queryByReqCode(reqCode, context.userId(), context.traceId())`；验证：编译通过且方法签名与既有只读 `searchSimilarRequirements` 风格一致
- [x] 2.2 确认 `toolCatalog()` 快照自动纳入新工具（遍历 `registry().all()`），无需额外改动；验证：`toolCatalog()` 返回的 Map 含 `rdmp_requirement_query_by_code`

## 3. 既有断言同步与回归

- [x] 3.1 更新 `RequirementWorkflowToolServiceTest#toolCatalogDeclaresPermissions`：`names()` 断言由"恰好含既有三个"扩展为含 `TOOL_QUERY_BY_CODE`；验证：该测试在新增工具后仍通过
- [x] 3.2 运行 `echannel-agent-rdmp` 全量测试 `mvn -q -pl echannel-agent-rdmp test`，确认无回归；验证：BUILD SUCCESS，既有 MCP/HTTP 契约测试全绿

## Workflow follow-up

- 评审通过后归档本变更（`openspec archive add-reqcode-query-tool`）。
- 归档前确认 delta spec `rdmp-dialogue-tool-calling` 已并入主 spec，"Four-tool catalog" 与新增"按需求编号精准查询工具" requirement 均落主 spec。

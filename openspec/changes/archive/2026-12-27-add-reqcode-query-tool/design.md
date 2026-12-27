# Design

## Context

受控 MCP 工具面由 `RequirementWorkflowToolService`（业务实现 + `McpToolAuthorization.Registry` 授权）与 `RequirementWorkflowMcpTools`（`@McpTool` 协议层暴露）两层组成。当前只读查询工具 `rdmp_requirement_search`（`searchSimilarTitles`）只能按标题关键词走 `RequirementService.page(null, null, null, keyword, 1, 10)` 的 `like` 模糊路径。`RequirementService.page(...)` 的 7 参重载已支持 `reqCode` 精确条件（`notBlank(reqCode)` 时 `REQ_CODE.eq`），HTTP `RequirementController#page` 已透传该条件，但 MCP 侧没有任何工具暴露"按编号精准查"。

约束：写工具默认拒绝（`McpToolAuthorization.authorize` 仅在 `descriptor.isWrite()` 且 `allowedTools` 未含工具名时拒绝），只读工具仅需 `X-User-Id`/`X-Trace-Id` 身份。工具清单由 `Registry` 注册，`RequirementWorkflowMcpTools#toolCatalog()` 据此生成快照。

## Goals / Non-Goals

**Goals:**
- 新增只读 MCP 工具 `rdmp_requirement_query_by_code`，按 `reqCode` 精确命中并返回该需求的只读详情（`reqCode`/`title`/`status`/`version`）。
- 复用既有 `RequirementService.page` 的 `reqCode` 精确条件，不新增 SQL 路径或新表字段。
- 与现有授权/日志/零写入约定一致：缺身份即拒绝、命中与未命中均零写入、统一 `log.info` 打点。

**Non-Goals:**
- 不改动 HTTP REST 层（`RequirementController`/`RequirementService` 已具备 `reqCode` 精确过滤）。
- 不引入审批、流转等写路径，不影响写工具默认拒绝口径与 UI 写授权勾选清单。
- 不修改 `McpPersistIdempotency` 幂等语义（本工具只读，不走幂等键）。

## Decisions

**1. 复用 `RequirementService.page` 的 `reqCode` 精确条件，而非新增专用查询方法。**
`page(null, null, null, null, reqCode, 1, 1)` 已能按编号精确命中且返回上限 1 条，语义与 HTTP 层一致。
- 备选：在 `RequirementService` 加 `findByReqCode(reqCode)` 专用方法。不取：`page` 重载已满足，新增方法会与既有 7 参重载重复且需额外 SQL 路径。
- 未命中（0 条）由 `page(...).getRecords()` 空列表自然表达，工具返回空 `Map`/标记字段，不抛 `1001`，避免"按编号查"误触发"详情不存在"语义。

**2. 工具入参形态为 `reqCode` 字符串，返回结构化为只读详情 Map。**
- 命中：`{reqCode, title, status, version, found: true}`；未命中：`{reqCode: <入参>, found: false}`。
- 备选：返回完整 `RequirementView`。不取：MCP 只读定位场景只需编号/标题/状态/版本四字段，返回面越小越不易泄露敏感列（`owner`/`reviewer` 等），与 `searchSimilarTitles` 只回标题的克制风格一致。

**3. 授权沿用只读默认放行：`McpToolAuthorization.authorize(descriptor, Set.of(), userId, traceId)`。**
新工具注册为 `PERMISSION_READ_ONLY`，`isWrite()` 为 false，`allowedTools` 传空集即放行，与 `searchSimilarTitles` 完全对齐。缺 `userId`/`traceId` 时由 `authorize` 抛 `ToolNotAuthorizedException`，零写入。

**4. 协议层 `RequirementWorkflowMcpTools` 新增一个 `@McpTool` 方法，参数仅 `reqCode`。**
方法体调 `service.queryByReqCode(reqCode, context.userId(), context.traceId())`。`toolCatalog()` 无需改动——它遍历 `registry().all()`，新工具注册进 `Registry` 后自动纳入快照。

## Risks / Trade-offs

- [`reqCode` 大小写/格式差异] → `RequirementService.page` 用 `REQ_CODE.eq`，要求调用方传精确值；未命中返回 `found:false` 而非报错，提示调用方核对编号。不做大小写归一，避免与存储层约定耦合。
- [新增只读工具使 `toolCatalog()` 快照从 3 项变 4 项] → 现有依赖快照比对的测试/文档需同步。测试 `toolCatalogDeclaresPermissions` 断言 `names()` 恰好含既有三个，需更新为含新工具；属预期变更，随本变更一起改。
- [未命中与"详情不存在"语义] → 本工具刻意不抛 `1001`，保持"定位查询"性质；若后续需要按编号取详情（含字典翻译）应走既有 U07 详情接口，不在本工具范围。

## Migration Plan

纯新增只读能力，无数据迁移。部署顺序：`echannel-agent-rdmp` 模块编译通过即可上线；新工具对既有调用方透明（未调用则无影响）。回滚：移除 `RequirementWorkflowToolService` 中 `TOOL_QUERY_BY_CODE` 常量、`queryByReqCode` 方法与 `Registry` 注册项，以及 `RequirementWorkflowMcpTools` 对应 `@McpTool` 方法即可。

## Open Questions

无。入参仅 `reqCode`、返回四字段只读详情、只读默认放行均为本变更明确口径，不影响 spec 与任务拆解。

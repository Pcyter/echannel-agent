# Proposal: 移除项目管理能力（需求平铺）

## Why

项目管理在当前内网演示产品里是一条完整的二级结构（项目 → 需求），带来跨模块耦合与两套独立的语义负担：需求创建/流转强依赖项目（`projectId` 必填、项目归档冻结 1003）、统计按项目分桶、字典多出 `PROJECT_STATUS` 类型、对话工具目录多出 3 个项目工具、前端多出一个项目视图与需求页的项目下拉/过滤/列。现在决定把项目管理整体从系统中移除，需求改为单层平铺，收敛掉这些耦合与专属错误码。

## What Changes

- **BREAKING 需求接口去掉项目维度**：`POST /api/v1/requirements` 请求体移除 `projectId`（不再必填、也不再校验项目存在与启用状态）；需求列表查询移除 `projectId` 过滤入参；需求列表与详情响应移除 `projectId` 字段；需求平铺存在，编号规则 `REQ-YYYYMMDD-XXXX` 与 8 状态机不变。
- **BREAKING 项目管理接口下线**：删除 U01-U04 四个接口（`POST /api/v1/projects`、`GET /api/v1/projects`、`GET /api/v1/projects/{id}`、`POST /api/v1/projects/{id}/archive`）及其服务层、DTO、实体与 Mapper；调用这些路径一律返回 HTTP 404、响应体 `code=1001`。
- **BREAKING 项目归档冻结语义与两条错误码退役**：流转校验链移除「项目归档」环节，错误码 1003（项目已归档禁止操作）与 1004（编码重复）不再产生，前端错误码文案映射与后端注释口径同步删除。
- **对话工具目录收敛为 3 工具**：删除 `rdmp_project_create` / `rdmp_project_query` / `rdmp_project_archive` 三个工具类及其 RDMP 客户端调用、DTO 记录、字段策略、对话字段推导中的项目编码生成逻辑；`LlmToolCallPlanner` 的工具目录由 6 项收敛为 3 项（`rdmp_requirement_create` / `rdmp_requirement_query` / `rdmp_requirement_approve`）；前端对话页与静态页的 WRITE 授权勾选由 4 项收敛为 2 项（新增需求、审批需求）。
- **对话新建需求不再需要项目**：`rdmp_requirement_create` 的参数由「`projectId` + `title` 必填」改为「`title` 必填」，提示词与参数绑定同步调整。
- **前端移除项目视图**：删除 `ProjectsView.vue` 与顶栏「项目」入口（视图由 5 个收敛为 4 个）；需求页移除「所属项目」下拉、项目列、项目过滤条件与按项目统计入参；8 状态统计卡保留，改为全局口径。
- **字典下线 `PROJECT_STATUS`**：字典类型与 2 个字典项从初始化脚本与存量库移除，内置字典由 4 类收敛为 3 类（`REQ_TYPE` / `REQ_PRIORITY` / `REQ_STATUS_LABEL`）。
- **数据层保留但不再读写**：`t_req_project` 表与 `t_req_requirement.project_id` 列**保留**在库中（不物理删除，便于回滚），但 `project_id` 改为可空并新增幂等迁移脚本；所有代码路径不再读写项目数据，历史需求数据不丢失。
- **OpenSpec 变更同步**：删除在途的 `rdmp-project-management` 变更（已被本变更取代）；修订在途 `chat-rdmp-tool-calling` 变更的规格与描述，把 6 工具目录收敛为 3 工具，避免两份在途变更互相矛盾。

## Capabilities

### New Capabilities

- `rdmp-requirement-management`: RDMP 需求管理能力在移除项目层级后的完整行为契约——需求创建/查询/详情/流转/评论/历史/统计的单层平铺语义、前端需求视图形态、对话式需求工具目录（3 工具与 2 项 WRITE 授权），以及项目管理能力下线的可观察边界（接口 404、视图入口消失、目录不含项目工具）。

### Modified Capabilities

- `rdmp-dialogue-tool-calling`（MODIFIED + REMOVED）：`chat-rdmp-tool-calling` 已于 2026-12-22 归档，其六工具目录与项目工具行为已固化进主规格，故本变更以该能力的主规格 MODIFIED 增量把工具目录收敛为三工具，并 REMOVED「项目 tools behavior」；`rdmp-project-management` 在途变更已删除，不在归档中留存。
- 需求管理能力本身在 `openspec/specs/` 中仍无主规格条目，故下线后的行为契约以新能力 `rdmp-requirement-management`（ADDED）承载。

## Impact

- **后端 rdmp**：删除 `web/ProjectController.java`、`web/ProjectDtos.java`、`service/ProjectService.java`、`entity/ReqProject.java`、`mapper/ReqProjectMapper.java`；改造 `entity/ReqRequirement.java`、`service/RequirementService.java`、`service/StatsService.java`、`service/DictService.java`、`web/RequirementController.java`、`web/RequirementDtos.java`、`web/StatsController.java`；`scripts/mysql/01_schema.sql`（`project_id` 改可空）、`scripts/mysql/02_dict_init.sql`（移除 `PROJECT_STATUS`）、新增 `scripts/mysql/04_requirement_project_id_nullable.sql`（幂等改列 + 清理 `PROJECT_STATUS` 字典）。
- **后端 app**：删除 `rdmp/ProjectCreateTool.java`、`rdmp/ProjectQueryTool.java`、`rdmp/ProjectArchiveTool.java`；改造 `rdmp/RdmpClient.java`、`rdmp/RdmpDtos.java`、`rdmp/RequirementCreateTool.java`、`rdmp/ToolFieldPolicy.java`、`rdmp/FieldDerivation.java`、`rdmp/LlmToolCallPlanner.java`、`rdmp/RequirementDialogueRuntime.java`、`src/main/resources/static/index.html`。
- **前端 web**：删除 `src/views/ProjectsView.vue`；改造 `src/App.vue`（视图与入口）、`src/api/rdmp.ts`（项目接口与类型、`projectId` 字段/参数）、`src/views/RequirementsView.vue`（项目下拉/列/过滤/统计入参）、`src/rdmp/store.ts`（错误码文案）、`src/components/ChatPanel.vue`（授权勾选）。
- **测试**：删除 `ProjectToolsTest`；调整 `ProjectServiceTest`（不存在，随服务删除）、`FieldPolicyTest`、`FieldDerivationTest`、`LlmToolCallPlannerTest`、`RequirementDialogueRuntimeTest`、`DialogueMemoryIntegrationTest`、`ChatControllerTest`、`DialogueSlotsTest`、`RedisSessionStoreTest`、`AgentApplicationTests`，以及 rdmp 侧 `ErrorMappingTest`、`ApiResponseAndTraceTest`、`TransitionActionTest`。
- **脚本与文档**：`scripts/smoke-rdmp.sh`、`spec.md`（FR-RD-01 删除、FR-RD-02/03/09 调整、错误码表、现状与迭代建议）、`docs/需求平台管理-功能需求文档.md`、`docs/rdmp-deliverables/1~14`、`README.md`、`docs/ARCHITECTURE.md`。
- **兼容性**：数据库数据不丢失（表与列保留，仅 `project_id` 改可空）；旧客户端调用项目接口得到 404/1001；前端必须与后端同步发布（旧前端会请求项目列表而失败）；数据库迁移脚本幂等可重复执行。

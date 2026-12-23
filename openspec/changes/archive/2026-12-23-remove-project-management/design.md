# Design

## Context

项目管理的代码面横跨四个模块，且不是「删一个视图」能覆盖的：

- **rdmp 后端**：项目专属 5 个文件（`ProjectController`、`ProjectDtos`、`ProjectService`、`ReqProject`、`ReqProjectMapper`）之外，需求侧强耦合项目：`RequirementService.create` 要求 `projectId` 并校验项目存在/启用（1001）、`page` 按项目过滤、`transition` 校验项目归档（1003）；`RequirementDtos.CreateRequirementRequest.projectId` 为必填；`StatsService`/`StatsController` 支持按项目统计；`DictService` 的引用扫描映射里有 `PROJECT_STATUS → t_req_project.status`。
- **app 后端**：3 个项目工具类（`ProjectCreateTool`/`ProjectQueryTool`/`ProjectArchiveTool`）、`RdmpClient` 的 4 个项目方法与 3 个类型常量、`RdmpDtos` 的 3 条项目记录、`LlmToolCallPlanner` 的 6 项工具目录、`ToolFieldPolicy` 的项目字段策略、`FieldDerivation.generateProjectCode` 与 `RequirementDialogueRuntime` 中「项目编码重复 → 重新生成」的重试分支、静态页 2 个授权勾选。
- **web 前端**：`ProjectsView.vue`（整页）、`App.vue` 的视图枚举与入口、`api/rdmp.ts` 的 4 个项目函数与 3 个类型、需求页的项目下拉/项目列/项目过滤/按项目统计入参、`store.ts` 的 1003/1004 文案、对话页 2 个授权勾选。
- **数据与文档**：`t_req_project` 表、`t_req_requirement.project_id`（当前 `BIGINT UNSIGNED NOT NULL`）、`PROJECT_STATUS` 字典类型与 2 个字典项、`scripts/smoke-rdmp.sh` 项目段、`spec.md` 与 `docs/rdmp-deliverables/1~14` 的口径。

两个硬约束决定了实现顺序：`project_id` 是 `NOT NULL` 且无默认值，代码不再写它就必须在应用发布前把列改可空；`PROJECT_STATUS` 字典项挂在 `t_req_project.status` 上，字典引用扫描依赖该映射，不清理就会留下指向死表的扫描逻辑。

## Goals / Non-Goals

**Goals:**

- 项目管理在**所有可观察面**上消失：后端路由、前端入口、对话工具目录、字典类型、错误码语义、冒烟与文档口径。
- 需求域保持完整可用：创建、分页查询、详情、编辑 diff + 乐观锁、8 状态流转、评论、历史、统计、字典与统一响应语义不变，只是去掉项目这一维度。
- 数据不丢失、可回滚：库结构只做「列改可空 + 字典清理」，不物理删表删列。

**Non-Goals:**

- 不做需求数据迁移或归属重写（历史 `project_id` 原值保留在库中，仅不在应用层读写）。
- 不改造编号规则、状态机、审批回调、字典引用扫描等与项目无关的能力。
- 不新增鉴权、审计通道或项目管理的历史查询能力。
- 不清理 `t_req_project` 表与其存量数据（本期保留）。

## Decisions

### D1 需求保留并平铺，项目维度整体消失

需求作为唯一业务实体存在：创建不再收 `projectId`，列表/详情不再返回项目标识，查询与统计不再按项目分桶，流转不再有「项目归档」环节。

- **理由**：需求域（编号、状态机、审批、评论、历史、统计）是演示主链「需求全生命周期」的主体，移除项目不应连带削弱它；去掉维度后需求集合变为全局，语义更简单。
- **替代方案（否决）**：需求一并删除（RDMP 整体下线）→ 丢失演示主链主体，超出「移除项目管理」的范围。

### D2 数据层保留表列，`project_id` 改可空，迁移幂等

`t_req_project` 表与 `t_req_requirement.project_id` 列保留；`project_id` 改为可空（`BIGINT UNSIGNED NULL DEFAULT NULL`）；新增 `scripts/mysql/04_requirement_project_id_nullable.sql`，用 `information_schema` 判定 + `PREPARE` 动态 DDL（照 `03_dict_item_version.sql` 范式）保证幂等；`01_schema.sql` 同步把该列声明为可空，保证新建库无需再改。`ReqRequirement` 实体删除 `projectId` 字段，插入语句不再包含该列。

- **理由**：`NOT NULL` 是硬约束——不改列则新建需求必然失败；保留列与表则回滚只需回退代码，数据零损失。
- **替代方案（否决）**：`DROP TABLE t_req_project` + `DROP COLUMN project_id` → 不可逆、需处理存量需求数据，违背「保留可回滚」。

### D3 遗留参数忽略而非报错

移除项目相关入参后，调用方仍传 `projectId`（query 或 body）时 SHALL 被忽略而非返回 1006：Spring 对未声明的 query 参数默认忽略，Spring Boot 默认关闭 Jackson 的未知字段失败策略。

- **理由**：内网演示常有多版本前端并存与脚本化调用，忽略遗留参数可让「删项目」这一步不炸掉存量调用方；错误只在「显式校验项目」时才必要，而项目已不存在。
- **代价**：旧前端仍会请求项目列表得到 404，因此前端必须与后端同批发布（见风险项）。

### D4 错误码 1003 / 1004 退役而非留空

项目归档类（1003）与项目编码重复类（1004）错误码不再产生，也不保留占位：前端 `errorText` 映射删除这两条，后端注释与 `spec.md` 错误码表同步删除。

- **理由**：留空码位会让「错误码表」与实际行为长期不一致，误导后续开发；退役后错误码集合为 1001/1002/1005/1006/1007/1008/1009/1010。
- **替代方案（否决）**：保留码位只文档标注「不再使用」→ 徒增维护噪音。

### D5 `PROJECT_STATUS` 字典类型与字典项一起下线

`02_dict_init.sql` 移除 `PROJECT_STATUS` 类型行与 2 个字典项；迁移脚本删除存量 `t_sys_dict_item` / `t_sys_dict_type` 中 `dict_type='PROJECT_STATUS'` 的行（幂等 DELETE）；`DictService` 的引用扫描映射表移除 `PROJECT_STATUS → t_req_project.status` 条目。

- **理由**：该字典项的引用扫描指向已下线实体表，保留会留下指向死表的查询；字典页与 `loadCoreDicts` 只消费 3 类需求字典，删除后前端无需改动。

### D6 对话工具目录收敛为 3 项，项目相关的对话逻辑一并清除

删除 3 个项目工具类、`RdmpClient` 的项目方法/常量/类型引用、`RdmpDtos` 的项目记录、`ToolFieldPolicy` 的项目条目、`FieldDerivation.generateProjectCode` 与 `RequirementDialogueRuntime` 中「1004 → 重新生成项目编码」的重试分支；`LlmToolCallPlanner` 目录收敛为创建/查询/审批需求 3 项；`rdmp_requirement_create` 的必填参数由「`projectId` + `title`」改为「`title`」；前端对话页与静态页的 WRITE 授权勾选由 4 项收敛为 2 项。

- **理由**：项目工具依赖已下线的 `/api/v1/projects`，保留必然是死代码；模型目录里留着永远失败的工具名会诱发幻觉与无效调用。目录外工具名一律拒绝的行为由既有工具白名单保证。
- **替代方案（否决）**：保留工具但调用即返回「已下线」→ 留下死代码与模型误用面。

### D7 前端移除项目视图，需求页同步去维度

删除 `ProjectsView.vue`；`App.vue` 的视图枚举与顶栏入口去掉 `projects`（视图 5 → 4）；`api/rdmp.ts` 删除 4 个项目函数与 3 个类型，需求视图类型与查询参数去掉 `projectId`；`RequirementsView.vue` 删除项目加载、项目名映射、项目列、项目下拉（创建表单的必填校验与「所属项目」表单项一并移除）、项目过滤与统计入参；`store.ts` 删除 1003/1004 文案。

- **理由**：项目视图与项目维度在需求页里是一体的，保留一半会产生「能选不能存」的死控件。

### D8 冒烟与测试口径随之下移

`scripts/smoke-rdmp.sh` 删除项目段（创建/列表/1004），需求创建去掉 `projectId`，统计去掉项目入参；新增「项目接口返回 404/1001」的断言，锁住「能力确实下线」而不是「顺带没了」。后端与 app 单测同步调整：删除项目工具单测，把引用项目工具/项目字段的用例改写为需求维度用例。

### D9 在途 OpenSpec 变更同步收敛

删除已被本变更取代的 `openspec/changes/rdmp-project-management`。**实施期修正（2026-12-23）**：`chat-rdmp-tool-calling` 已于 2026-12-22 归档，六工具目录与项目工具行为已固化进 `openspec/specs/rdmp-dialogue-tool-calling/spec.md`，因此原「改在途增量规格」的做法失效，改为本变更新增该能力的 MODIFIED（三工具目录、默认拒绝授权、需求工具行为）与 REMOVED（项目工具行为）增量，归档时由 OpenSpec 合并进主规格。

- **理由**：归档后的主规格是唯一权威来源；若不改，主规格仍声明六工具，与本变更的实现结果矛盾，后续任何一次归档都会把它固化。
- **替代方案（否决）**：直接手改主规格 → 绕过 OpenSpec 的增量/归档流程，规格与变更历史脱节。

## Risks / Trade-offs

- [旧前端 + 新后端不兼容：旧前端请求项目列表得到 404，需求页项目下拉加载失败] → 前后端同批发布；前端需求页的项目下拉本批即删除，发布顺序为「数据库迁移 → 后端 → 前端」。
- [迁移未执行即发布后端：需求插入因 `project_id NOT NULL` 失败] → 迁移脚本先行且幂等；`01_schema.sql` 同步改可空，新建库无需额外操作；冒烟脚本第一步即验证新建需求成功。
- [历史需求的 `project_id` 原值保留但应用不可见，归属信息在界面上「消失」] → 接受：库中保留原值，回滚代码即可恢复展示；本期不做归属重写。
- [存量库 `PROJECT_STATUS` 字典项残留导致字典页出现空类型] → 迁移脚本幂等 DELETE；字典页按类型拉取，删除后不再出现。
- [模型仍可能输出已下线项目工具名] → 目录外工具名一律拒绝（既有白名单行为），不产生任何写入；提示词目录同步收敛。
- [文档口径陈旧（spec.md、交付物 1~14、UAT 报告）导致后续评审误判] → 文档同步作为本变更的独立任务组完成，并在归档前逐项核对。
- [删除文件较多，误删共享代码] → 删除清单逐项在任务中点名，并要求每组结束时跑 `mvn -q test` 与 `npm run typecheck`。

## Migration Plan

1. **数据库**：`scripts/mysql/04_requirement_project_id_nullable.sql`（`project_id` 改可空 + 清理 `PROJECT_STATUS` 字典），幂等可重复执行；`scripts/mysql/01_schema.sql`、`02_dict_init.sql` 同步调整（新建库即为下线后结构，脚本序列变为 01→02→03→04）。
2. **rdmp 后端**：删除 5 个项目文件；需求域去项目维度（实体、DTO、Controller、Service、统计、字典扫描映射）；错误码与注释口径更新；`mvn -q -pl echannel-agent-rdmp -am test` 通过后打包重启（8084）。
3. **app 后端**：删除 3 个项目工具类与相关客户端/DTO/策略/推导逻辑；工具目录收敛为 3；`rdmp_requirement_create` 去掉 `projectId`；静态页授权勾选收敛；`mvn -q test` 通过后打包重启（8081）。
4. **web 前端**：删除 `ProjectsView.vue`；`App.vue`、`api/rdmp.ts`、`RequirementsView.vue`、`rdmp/store.ts`、`components/ChatPanel.vue` 去项目维度；`npm run typecheck && npm run build` 通过。
5. **脚本与文档**：`scripts/smoke-rdmp.sh` 去项目段并补 404 断言；`spec.md`、`docs/需求平台管理-功能需求文档.md`、`docs/rdmp-deliverables/1~14`、`README.md`、`docs/ARCHITECTURE.md` 口径同步。
6. **验证**：`mvn -q test`、`npm run typecheck && npm run build`、`scripts/smoke-rdmp.sh` 全绿；浏览器走查需求全链（新建 → 流转 → 评论 → 历史 → 统计）与对话三工具，控制台 0 error。
7. **回滚**：代码按 git 回退到变更前提交；数据层反向操作仅需把 `project_id` 改回 `NOT NULL`（历史行已有值，新行为空的需求行需先回填）；`PROJECT_STATUS` 字典可由 `02_dict_init.sql` 重新初始化。

## Open Questions

- 历史需求的 `project_id` 原值是否需要在只读位置（如需求详情）展示为历史归属——可延后，不影响本期规格与任务拆分。
- 对话侧是否需要为「无项目」补一个默认归属占位概念——本期不做，避免为已下线维度保留新语义。

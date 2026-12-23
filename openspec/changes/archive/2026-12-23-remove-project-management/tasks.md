# Tasks

## 1. 数据库结构下线

- [x] 1.1 `scripts/mysql/01_schema.sql` 将 `t_req_requirement.project_id` 改为 `BIGINT UNSIGNED NULL DEFAULT NULL` 并把注释标注为「历史遗留列，应用不再写入」；验证：新建库执行 01 脚本后插入一条不带 `project_id` 的需求成功
- [x] 1.2 `scripts/mysql/02_dict_init.sql` 移除 `PROJECT_STATUS` 字典类型行与其 2 个字典项；验证：执行后字典类型表只剩 3 类需求字典
- [x] 1.3a 新增 `scripts/mysql/04_requirement_project_id_nullable.sql`（照 `03_dict_item_version.sql` 的 `information_schema` 判定 + `PREPARE` 动态 DDL 范式）：幂等把 `project_id` 改可空；验证：在旧库上连续执行两次均成功（退出码 0），需求数据行数不变（25 行）
- [x] 1.3b 同一脚本幂等 `DELETE` 存量 `t_sys_dict_item` / `t_sys_dict_type` 中 `dict_type='PROJECT_STATUS'` 的行；验证：字典中不再有 `PROJECT_STATUS`（随 1.2 字典下线一并做）
- [x] 1.4 更新建库与演示文档中的脚本序列为 01→02→03→04；验证：按新序列在空库完整执行一遍无报错

## 2. rdmp 后端移除项目管理

- [x] 2.1 删除 `web/ProjectController.java`、`web/ProjectDtos.java`、`service/ProjectService.java`、`entity/ReqProject.java`、`mapper/ReqProjectMapper.java`；验证：`mvn -q -pl echannel-agent-rdmp -am -DskipTests package` 编译通过
- [x] 2.2a `web/RequirementDtos.java` 的 `CreateRequirementRequest` 去掉必填 `projectId`；验证：创建请求体不带项目标识，创建成功（`code=0`）
- [x] 2.2b `entity/ReqRequirement.java` 删除 `projectId` 字段与访问器、`RequirementView` 去掉 `projectId`；验证：需求创建/详情响应体中不再出现项目标识字段
- [x] 2.3a `service/RequirementService.java`：`create` 去掉项目存在性校验（1001）与 `projectId` 入参、`transition` 去掉项目归档校验（1003）；验证：新建需求不带项目可成功（`projectId: null`），带遗留 `projectId` 参数被忽略而不报错，主链五步流转全通（版本 1→6）
- [x] 2.3b `RequirementService` 清理对 `ReqProjectMapper`/`ReqProject` 的死依赖（字段、构造参数、import 一并移除）
- [x] 2.3c `page` 去掉项目过滤；验证：分页接口不再接受项目过滤入参
- [x] 2.4a `web/RequirementController.java` 去掉 `projectId` 入参；
- [x] 2.4b `web/StatsController.java` 与 `service/StatsService.java` 去掉项目维度，只返回全局 8 状态计数（含 0 值）；验证：统计接口返回 8 个状态键且为全局口径
- [x] 2.5 `service/DictService.java` 移除 `PROJECT_STATUS → t_req_project.status` 的引用扫描映射与相关注释；验证：字典项删除的引用校验不再查询 `t_req_project`
- [x] 2.6 调整 rdmp 单测：`ErrorMappingTest`、`ApiResponseAndTraceTest`、`TransitionActionTest` 中的项目相关断言改为需求维度，并新增「四个项目路径返回 HTTP 404 且 `code=1001`」的控制器级断言；验证：`mvn -q -pl echannel-agent-rdmp -am test` 全绿

## 3. app 后端移除项目工具

- [x] 3.1 删除 `rdmp/ProjectCreateTool.java`、`rdmp/ProjectQueryTool.java`、`rdmp/ProjectArchiveTool.java`；`rdmp/ToolFieldPolicy.java` 删除项目工具条目并去掉 `rdmp_requirement_create` 的 `projectId` 必填项；验证：工具清单中不再出现任何项目工具
- [x] 3.2a `rdmp/RequirementCreateTool.java` 的 `Input` 去掉 `projectId` 且必填校验改为仅 `title`、描述与摘要文案去掉项目字段；`rdmp/RdmpDtos.java` 的 `CreateRequirementRequest` 去掉 `projectId`；验证：对话创建需求的请求体不含项目标识
- [x] 3.2b `rdmp/RdmpClient.java` 删除 3 个项目常量、4 个项目方法与 3 个项目类型引用；`rdmp/RdmpDtos.java` 删除 3 条项目记录
- [x] 3.3 `rdmp/FieldDerivation.java` 删除 `generateProjectCode` 与 `projectCode` 分支；`rdmp/RequirementDialogueRuntime.java` 删除「项目编码重复 → 重新生成」的重试分支；验证：编译通过且不再生成项目编码
- [x] 3.4 `rdmp/LlmToolCallPlanner.java` 的工具目录收敛为创建/查询/审批需求 3 项；`src/main/resources/static/index.html` 删除创建项目与归档项目两个授权勾选；验证：提示词目录只含 3 个需求工具，静态页只有 2 个 WRITE 勾选
- [x] 3.5 调整 app 单测：删除 `ProjectToolsTest`，并把 `FieldPolicyTest`、`FieldDerivationTest`、`LlmToolCallPlannerTest`、`RequirementDialogueRuntimeTest`、`DialogueMemoryIntegrationTest`、`ChatControllerTest`、`DialogueSlotsTest`、`RedisSessionStoreTest`、`AgentApplicationTests` 中的项目工具用例改写为需求维度；验证：`mvn -q -pl echannel-agent-app -am test` 全绿

## 4. web 前端移除项目视图

- [x] 4.1 删除 `src/views/ProjectsView.vue`；`src/App.vue` 删除其 import、`ViewName` 中的 `projects`、顶栏入口项与模板分支；验证：`npm run typecheck` 通过，顶栏视图入口为对话/状态/需求/字典四项
- [x] 4.2 `src/api/rdmp.ts` 删除 4 个项目函数与 3 个项目类型，`RequirementView` / `RequirementQuery` / `CreateRequirementRequest` 去掉 `projectId`，`requirementStats` 去掉入参；验证：`npm run typecheck` 通过且类型中无项目字段
- [x] 4.3 `src/views/RequirementsView.vue` 删除项目列表加载与项目名映射、项目列、项目下拉（创建表单的「所属项目」表单项与必填校验一并删除）、项目过滤条件与统计入参；验证：浏览器走查确认需求列表无项目列、新建需求无需选择项目、统计卡为全局口径
- [x] 4.4 `src/rdmp/store.ts` 的 `errorText` 删除 1003、1004 两条文案；`src/components/ChatPanel.vue` 的写工具授权勾选由 4 项收敛为 2 项（新增需求、审批需求）；验证：`npm run typecheck && npm run build` 通过，授权勾选项与后端 WRITE 工具目录一致

## 5. 冒烟脚本与文档口径

- [x] 5.1 `scripts/smoke-rdmp.sh` 删除项目段（创建/列表/1004 断言），需求创建去掉 `projectId`，统计去掉项目入参，并新增四个项目路径返回 HTTP 404 且 `code=1001` 的断言；验证：脚本执行全绿且断言总数与说明一致
- [x] 5.2 `spec.md` 删除 FR-RD-01，FR-RD-02/03/09/11 去掉项目维度与 1003/1004 错误码，同步 §3.2 演示路径、§4 范围、§5.4 存储、§8 现状对照、§9 风险、§10 迭代建议；验证：文档中不再存在「项目视图/项目归档/项目编码」等对外口径（仅保留历史遗留列的说明）
- [x] 5.3 `docs/需求平台管理-功能需求文档.md`、`docs/rdmp-deliverables/1~14`、`README.md`、`docs/ARCHITECTURE.md` 同步去项目口径；验证：逐份检索「项目」确认剩余提及均为历史遗留列或迁移说明

## 6. OpenSpec 变更同步

- [x] 6.1 【实施期修正：该变更已于 2026-12-22 归档，目标改为主规格】新增本变更增量 `specs/rdmp-dialogue-tool-calling/spec.md`：把「六工具目录与白名单」MODIFIED 为三工具目录，REMOVED「项目 tools behavior」，WRITE 工具授权收敛为新增需求与审批需求；验证：`openspec validate remove-project-management --strict` 通过，增量与本变更规格的工具目录口径一致
- [x] 6.2 【实施期修正】归档变更与主规格陈述不符处：在 `proposal.md`「Modified Capabilities」与 `design.md` D9 记录「在途变更已归档、改以主规格 MODIFIED 增量收敛」的修正说明；验证：提案与设计不再声称「openspec/specs 为空」或「需改在途变更」
- [x] 6.3 确认已被取代的 `openspec/changes/rdmp-project-management` 目录已删除；验证：`openspec list` 中不再出现该变更

## 7. 集成验证

- [x] 7.1 端到端复验：`mvn -o clean test` 127 项 0 失败、`npm run typecheck && npm run build` 退出码 0、`scripts/smoke-rdmp.sh` 对 8084 新包 PASS=26 FAIL=0；浏览器走查四视图 + 需求全链（新建 REQ-20261223-0006 → 提交评审 → 审批通过 → 评论 → 历史 4 条 → 全局 8 状态与 total 联动）、字典仅 3 类型、工具清单 5 项无项目工具、控制台 0 error/warn；对话侧「未授权拒绝」实测降级 ToolCallInvalid 且未执行工具，「授权成功」分支受 mock 通道限制（MockRawModelGateway 只回纯文本）由 `RequirementDialogueRuntimeTest`/`LlmToolCallPlannerTest` 覆盖

## 本轮实施记录（2026-12-22，范围限定：仅创建链路）

本轮只做「需求创建链路取消项目标识」，不推进项目工具/接口/前端下线（3.x、4.x、2.1 等保持未勾选）。

- 已提交：`1796bc0` feat(rdmp)（创建请求体去 projectId、create 去项目校验、transition 去 1003、清理 ReqProjectMapper 死依赖、01_schema.sql 可空、新增 04 幂等迁移脚本）、`c0fc23b` feat(app)（对话创建工具 Input 去 projectId、必填仅 title、描述与摘要去项目字段、对应单测）。
- 库侧验证：`04_requirement_project_id_nullable.sql` 在演示库连续执行两次退出码均为 0，列已可空、注释已更新为「历史遗留列，应用不再写入」，需求存量 25 行未变。
- 端到端验证（临时实例 18084，未动在跑的 8084）：不带 projectId 创建成功（`code=0`、`projectId: null`、`status: DRAFT`）；标题缺失返回 `code=1006`；仍带 projectId 被忽略不报错且落库为 NULL；主链五步流转全通（DRAFT→REVIEWING→SCHEDULED→DEVELOPING→ACCEPTED→CLOSED，版本 1→6）；存量需求（`project_id` 有值）流转正常。
- 回归：`mvn -o -pl echannel-agent-app,echannel-agent-rdmp -am test` 全绿（app 68 项、rdmp 14 项）；用 `git worktree` 在干净检出上验证两笔提交各自独立可编译、测试全绿。
- 遗留：`ReqRequirement.projectId` 与 `RequirementView.projectId` 仍保留（2.2b），`page` 仍接受项目过滤（2.3c），字典 `PROJECT_STATUS` 未下线（1.2/1.3b）。

## Workflow follow-up

- 评审通过后归档本变更，并将 `specs/rdmp-requirement-management/spec.md` 同步到主规格。
- 归档前确认 `scripts/mysql/04_requirement_project_id_nullable.sql` 已在演示库执行、`chat-rdmp-tool-calling` 变更已同步修订，且 `spec.md` §8 现状对照与 §10 迭代建议已更新。

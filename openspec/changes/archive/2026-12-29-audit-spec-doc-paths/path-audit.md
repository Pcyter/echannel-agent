# 三份对外口径文档路径普查清单

> 变更：`audit-spec-doc-paths`（OpenSpec，`skip_specs: true`）　基线日期：2026-12-29　基线提交：`c77f261`（工作区在此基础上含本变更改动）
> 普查对象：`spec.md`、`README.md`、`docs/ARCHITECTURE.md`　判定工具：`logs/_audit.ps1`（gitignored，可复跑）

## 1. 口径与方法

- **抽取范围**：只取反引号包裹的片段（`` `...` ``）。全文正则会把自然语言里的斜杠误判为路径，噪声过大。
- **去掉行号尾巴**：`path/File.java:12-34` 剥成 `path/File.java` 再核存在性；行号本身只做「是否越界」的粗检，不做逐段讲解。
- **判定靠全仓索引**：脚本一次性建立全仓文件索引（排除 `target`、`node_modules`、`.git`），按「完整相对路径 → 文件名唯一命中」两级匹配，避免逐条 `Test-Path` 造成的漏判。
- **五类判定**：有效（EXISTS/BARE/ARCHIVED）、漂移（DRIFT，旧位置无、新位置有）、失效（DEAD，任何位置都无）、目录失效（DEAD_DIR）、歧义（AMBIG，多个同名候选）。
- **免检规则**（命中即不改文档，理由写入本清单）：通配/占位（`*`、`{a,b}`、`<xxx>`）、组合写法（`xxx.sh/.ps1`）、历史段（`spec.md` 修订记录、§10.2 基线快照、§10.3 在途状态、附录 A）、同句已声明「已删除/已下线/已并入」的引用、缺失断言（如「无 CI」）、建议新建目录（如 `docs/adr/`）、构建产物名。

## 2. 普查结果

反引号片段总计 **2404** 条，其中判为非路径 **2002** 条，进入路径判定 **402** 条。

| 判定 | 条数 | 处置 |
|---|---|---|
| AMBIG | 1 | 按上下文确认或已改写 |
| ARCHIVED | 17 | 指向 archive 内历史变更，无需处理 |
| BARE | 148 | 有效（文件名唯一命中），无需处理 |
| DEAD | 35 | 多数免检（见逐条理由），少量已改写或就地标注下线 |
| DEAD_DIR | 3 | 同 DEAD |
| EXISTS | 198 | 有效，无需处理 |

| 文档 | 进入判定的片段 |
|---|---|
| `docs/ARCHITECTURE.md` | 40 |
| `README.md` | 25 |
| `spec.md` | 337 |

**本轮主要改写（按成因归组）**

1. **模块合并后的路径迁移**（`consolidate-modules-and-unify-dto`）：`echannel-agent-model`/`echannel-agent-tools` 并入 `echannel-agent-core`（`core/model`、`core/tool/impl`），`echannel-agent-config` 并入 `echannel-agent-common`（`common/src/main/resources/config`），`app/web/*` 归位到 `app/controller`、`app/dto`。
2. **运行时拆分的路径迁移**（`graph-agentscope-a2a-split`）：对话/会话/rdmp 工具类从 `echannel-agent-app` 移到 `echannel-agent-runtime`。
3. **网关类补全**：`filter/*`、`config/*` 统一补 `echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/` 前缀。
4. **前端路径补全**：`src/api/*`、`src/views/*`、`App.vue`、`types.ts` 补 `echannel-agent-web/` 前缀。
5. **`.../` 简写展开**：§10.1 证据表中的 `.../rdmp/Xxx.java` 之类改为具体模块下的完整路径，个别通配（`Requirement*Tool.java`）改成四个类名逐一列出。
6. **已下线能力就地标注**（不改结论、只标明下线）：网关 30s 探活与 `/api/v1/gateway/health` 健康聚合（`slim-code-30` 6.6 已删 `HealthProbeService`/`GatewayHealthController`，实测 404）、内存态审批 `ApprovalService`/`ApprovalRequest`（`remove-legacy-inmemory-approval`）、多 Agent 任务包 `app/p3`/`TaskRunResponse`（`remove-p3-task-package`）。
7. **事实纠偏**：§7.6 原写「均未引入 AgentScope 依赖」，实际根 pom 已置 `agentscope.version=2.0.5`，`app`/`runtime` 各引 `agentscope-core`，runtime 另引 A2A/AG-UI starter，已改为现状描述；`echannel-agent-runtime-exec.jar` 更正为 `echannel-agent-runtime.jar`；`11.决策记录.md` 更正为 `11.需求平台管理_决策记录.md`。

## 3. 逐条清单

逐条列出每个文档中进入判定的全部条目（含有效项，便于复核）；「文档:行」的行号为普查当时行号，改写后可能已漂移，定位以片段文本为准。

### `docs/ARCHITECTURE.md`

| 行 | 片段 | 类别 | 判定 | 理由 | 处置 |
|---|---|---|---|---|---|
| 4 | `pom.xml` | FILE | 有效 | 路径存在 | 无需处理 |
| 5 | `openspec/changes/archive/2026-12-29-audit-spec-doc-paths/path-audit.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 48 | `application-*.yml` | FILE_WILD | 免检（通配/占位） | 通配符、花括号枚举或 <占位符>，非可核对单一路径 | 免检 |
| 48 | `config/*.yml` | FILE_WILD | 免检（通配/占位） | 通配符、花括号枚举或 <占位符>，非可核对单一路径 | 免检 |
| 48 | `echannel-agent-common/src/main/resources/config/` | DIR | 有效 | 路径存在 | 无需处理 |
| 48 | `logback-spring.xml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 51 | `echannel-agent-web/src/` | DIR | 有效 | 路径存在 | 无需处理 |
| 73 | `openspec/changes/remove-p3-task-package` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 85 | `ToolRegistry.java:44-45` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 86 | `GuardedModelGateway.java:30-53` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 86 | `ModelGatewayConfig.java:17-20` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 87 | `DefaultDataClassifier.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 87 | `DefaultGatekeeper.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 88 | `DefaultMasker.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 89 | `Slf4jAuditLogger.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 90 | `ApprovalService.java` | FILE | 免检（已注明下线） | 同句/同段已标注随 remove-legacy-inmemory-approval 下线 | 免检 |
| 91 | `TraceContext.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 91 | `TraceIdFilter.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 95 | `AdminController.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 95 | `TraceIdFilter.java:32` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 96 | `ApprovalRequest.java:39-49` | FILE | 免检（已注明下线） | 同句/同段已标注随 remove-legacy-inmemory-approval 下线 | 免检 |
| 97 | `DashScopeRawModelGateway.java:34` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 97 | `OllamaRawModelGateway.java:31` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 97 | `openspec/changes/remediate-dev-standards-violations` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 105 | `application.yml:2` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 106 | `application.yml:38` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 107 | `application.yml:35-36` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 108 | `application.yml:47` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 109 | `application.yml:50` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 110 | `application.yml:17-18` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 111 | `application.yml:59` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 112 | `application.yml:53` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 144 | `.claude/skills/dev-standards/SKILL.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 152 | `docs/adr/` | DIR | 免检（建议新建目录） | 同句为「应另建 docs/adr/」的建议，非现有引用 | 免检 |
| 229 | `application-local.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 240 | `ChatPanel.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 240 | `echannel-agent-web/src/api/agui.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 245 | `scripts/demo-up.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 257 | `echannel-agent-web/src/views/GraphWorkflowView.vue` | FILE | 有效 | 路径存在 | 无需处理 |
| 258 | `App.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |

### `README.md`

| 行 | 片段 | 类别 | 判定 | 理由 | 处置 |
|---|---|---|---|---|---|
| 5 | `docs/` | DIR | 有效 | 路径存在 | 无需处理 |
| 5 | `openspec/` | DIR | 有效 | 路径存在 | 无需处理 |
| 5 | `openspec/changes/` | DIR | 有效 | 路径存在 | 无需处理 |
| 5 | `openspec/specs/` | DIR | 有效 | 路径存在 | 无需处理 |
| 22 | `openspec/changes/archive/` | DIR | 有效 | 路径存在 | 无需处理 |
| 28 | `application-*.yml` | FILE_WILD | 免检（通配/占位） | 通配符、花括号枚举或 <占位符>，非可核对单一路径 | 免检 |
| 28 | `config/*.yml` | FILE_WILD | 免检（通配/占位） | 通配符、花括号枚举或 <占位符>，非可核对单一路径 | 免检 |
| 31 | `echannel-agent-runtime.jar` | FILE | 有效（构建产物） | Maven 打包产物名，未打包时磁盘上不存在属正常 | 无需处理 |
| 54 | `echannel-agent-rdmp/src/main/resources/application.yml:10-14` | FILE | 有效 | 路径存在 | 无需处理 |
| 118 | `application.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 124 | `application-<profile>.yml` | FILE_WILD | 免检（通配/占位） | 通配符、花括号枚举或 <占位符>，非可核对单一路径 | 免检 |
| 124 | `application.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 130 | `application.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 155 | `application-newland.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 155 | `openspec/changes/model-truncation-empty-reply` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 177 | `vite.config.ts` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 181 | `echannel-agent-app/src/main/resources/application.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 259 | `openspec/changes/archive/2026-12-27-annotate-chat-stream-call-chain` | DIR | 有效 | 路径存在 | 无需处理 |
| 278 | `ChatPanel.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 278 | `echannel-agent-web/src/api/agui.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 278 | `echannel-agent-web/src/api/client.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 292 | `data/a2a-tasks/a2a-analyze-<workflowId>.json` | FILE_WILD | 免检（通配/占位） | 通配符、花括号枚举或 <占位符>，非可核对单一路径 | 免检 |
| 345 | `echannel-agent-web/src/api/graphWorkflow.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 388 | `openspec/changes/remove-p3-task-package` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 397 | `design.md` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |

### `spec.md`

| 行 | 片段 | 类别 | 判定 | 理由 | 处置 |
|---|---|---|---|---|---|
| 14 | `docs/需求平台管理-功能需求文档.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 14 | `docs/ARCHITECTURE.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 14 | `docs/rdmp-deliverables/` | DIR | 有效 | 路径存在 | 无需处理 |
| 14 | `openspec/changes/` | DIR | 有效 | 路径存在 | 无需处理 |
| 14 | `openspec/specs/` | DIR | 有效 | 路径存在 | 无需处理 |
| 14 | `README.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 14 | `scripts/` | DIR | 有效 | 路径存在 | 无需处理 |
| 16 | `docs/ARCHITECTURE.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 18 | `docs/ARCHITECTURE.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 18 | `openspec/changes/archive/2026-12-29-audit-spec-doc-paths/path-audit.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 18 | `README.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 26 | `openspec/changes/model-truncation-empty-reply` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 27 | `docs/P3-协作框架执行方案.md` | FILE | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 27 | `openspec/changes/remove-p3-task-package` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 50 | `docs/项目运行测试方案.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 50 | `docs/需求平台管理_可行性审核报告.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 50 | `docs/AI协作治理框架-实施方案.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 50 | `docs/P3-协作框架执行方案.md` | FILE | 免检（已删文档的历史引用） | 该文档已随 remove-p3-task-package 删除，正文已注明 | 免检 |
| 50 | `openspec/` | DIR | 有效 | 路径存在 | 无需处理 |
| 57 | `demo-up.sh` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 57 | `scripts/demo-up.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 58 | `echannel-agent-app/src/main/resources/application.yml:13-14` | FILE | 有效 | 路径存在 | 无需处理 |
| 75 | `scripts/e2e-smoke.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 75 | `scripts/smoke-rdmp.sh` | FILE | 有效 | 路径存在 | 无需处理 |
| 79 | `02_dict_init.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 79 | `03_dict_item_version.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 79 | `04_requirement_project_id_nullable.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 79 | `scripts/mysql/01_schema.sql` | FILE | 有效 | 路径存在 | 无需处理 |
| 112 | `echannel-agent-web/src/App.vue` | FILE | 有效 | 路径存在 | 无需处理 |
| 131 | `scripts/demo-up.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 131 | `scripts/demo-up.sh` | FILE | 有效 | 路径存在 | 无需处理 |
| 136 | `docs/rdmp-deliverables/` | DIR | 有效 | 路径存在 | 无需处理 |
| 136 | `scripts/e2e-smoke.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 136 | `scripts/smoke-rdmp.sh` | FILE | 有效 | 路径存在 | 无需处理 |
| 148 | `openspec/changes/remove-p3-task-package` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 173 | `echannel-agent-web/src/App.vue` | FILE | 有效 | 路径存在 | 无需处理 |
| 173 | `echannel-agent-web/vite.config.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 174 | `echannel-agent-gateway/src/main/resources/application.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 175 | `echannel-agent-app/src/main/resources/application.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 176 | `echannel-agent-rdmp/src/main/resources/application.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 177 | `02_dict_init.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 177 | `03_dict_item_version.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 177 | `04_requirement_project_id_nullable.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 177 | `scripts/mysql/01_schema.sql` | FILE | 有效 | 路径存在 | 无需处理 |
| 179 | `echannel-agent-gateway/src/main/resources/application.yml:17-35` | FILE | 有效 | 路径存在 | 无需处理 |
| 184 | `echannel-agent-core/src/main/java/com/nxch/agent/core/model/ModelGatewayConfig.java:15-21` | FILE | 有效 | 路径存在 | 无需处理 |
| 190 | `application.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 191 | `application.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 196 | `application-newland.yml:4-7` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 196 | `application.yml:13-14` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 202 | `application-newland.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 202 | `echannel-agent-app/src/main/resources/application.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 204 | `AgentProperties.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 204 | `application-newland.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 204 | `application-newland.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 204 | `NewlandRawModelGateway.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 205 | `AgentScopeDialogueRuntime.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 205 | `application-newland.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 206 | `echannel-agent-common/src/main/resources/config/datasource.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 207 | `echannel-agent-common/src/main/resources/config/redis.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 208 | `scripts/e2e-smoke.sh/.ps1` | FILE | 免检（组合写法） | 同一脚本两种后缀并列写法，非单一路径 | 免检 |
| 209 | `echannel-agent-web/.env.development` | DIR | 有效 | 路径存在 | 无需处理 |
| 209 | `echannel-agent-web/src/gateway/config.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 210 | `echannel-agent-app/src/main/resources/application.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 212 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/config/AgentProperties.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 213 | `Application.yml:65-68` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 213 | `RdmpProperties.java:10-18` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 214 | `application.yml:59-60` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 215 | `echannel-agent-gateway/src/main/resources/application.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 218 | `application.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 223 | `echannel-agent-web/src/api/client.ts:20-27` | FILE | 有效 | 路径存在 | 无需处理 |
| 224 | `DialogueSlots.java:25` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 224 | `InMemorySessionStore.java:40-43` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 224 | `RedisSessionStore.java:54-62` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 224 | `SessionData.java:9-18` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 238 | `ChatRequest.java:8-22` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 238 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AgentScopeDialogueRuntime.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 239 | `DefaultDataClassifier.java:18-24` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 239 | `DefaultMasker.java:23-62` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 239 | `GuardedModelGateway.java:29-54` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 245 | `openspec/specs/rdmp-dialogue-tool-calling/spec.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 246 | `openspec/specs/agent-dialogue-memory-reasoning/spec.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 248 | `DefaultAgentRuntime.java:17-69` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 252 | `openspec/changes/remove-project-management` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 264 | `echannel-agent-web/src/rdmp/store.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 265 | `02_dict_init.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 265 | `03_dict_item_version.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 265 | `04_requirement_project_id_nullable.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 265 | `04_requirement_project_id_nullable.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 265 | `scripts/mysql/01_schema.sql` | FILE | 有效 | 路径存在 | 无需处理 |
| 273 | `echannel-agent-gateway/src/main/resources/application.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 283 | `App.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 283 | `package.json` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 291 | `client.ts:30-36` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 291 | `http.ts` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 303 | `ChatController.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 303 | `ChatRequest.java:8-22` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 304 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AgentScopeDialogueRuntime.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 307 | `ChatPanel.vue:136` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 308 | `DialogueSlots.java:25-27` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 308 | `InMemorySessionStore.java:40-43` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 308 | `RedisSessionStore.java:54-127` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 308 | `SessionData.java:9-18` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 309 | `DefaultAgentRuntime.java:61-69` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 309 | `GuardedModelGateway.java:29-54` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 310 | `ChatPanel.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 310 | `echannel-agent-app/src/main/resources/static/index.html` | FILE | 有效 | 路径存在 | 无需处理 |
| 318 | `openspec/changes/agentscope-qa-runtime` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 320 | `DefaultAgentRuntime.java:26` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 320 | `openspec/changes/qa-positioning-copy` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 321 | `RequirementDialogueRuntime.java:247-249` | FILE | 免检（已注明移除/并入） | §7 引用说明与同句已声明该类已移除或已并入 | 免检 |
| 323 | `ChatPanel.vue:136` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 324 | `App.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 324 | `App.vue:49-62` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 325 | `ChatPanel.vue:123-125` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 325 | `DefaultAgentRuntime.java:62-68` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 325 | `GlobalExceptionHandler.java:34-38` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 326 | `index.html:292-298` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 326 | `openspec/changes/qa-positioning-copy` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 327 | `LlmToolCallPlanner.java:127-140` | FILE | 免检（已注明移除/并入） | §7 引用说明与同句已声明该类已移除或已并入 | 免检 |
| 327 | `RequirementDialogueRuntime.java:71` | FILE | 免检（已注明移除/并入） | §7 引用说明与同句已声明该类已移除或已并入 | 免检 |
| 329 | `AgentProperties.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 329 | `client.ts:34` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 426 | `DialogueSlots.java:25-27` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 432 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/config/AgentProperties.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 434 | `InMemorySessionStore.java:40-43` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 434 | `RedisSessionStore.java:54-62` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 441 | `ChatRequest.java:8-22` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 468 | `ApiResponse.java:5-13` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 488 | `echannel-agent-web/src/types.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 488 | `Evidence.ts` | FILE | 免检（已注明移除/并入） | §7 引用说明与同句已声明该类已移除或已并入 | 免检 |
| 492 | `echannel-agent-app/pom.xml` | FILE | 有效 | 路径存在 | 无需处理 |
| 492 | `echannel-agent-runtime/pom.xml` | FILE | 有效 | 路径存在 | 无需处理 |
| 492 | `pom.xml` | FILE | 有效 | 路径存在 | 无需处理 |
| 495 | `echannel-agent-core/src/main/java/com/nxch/agent/core/runtime/AgentRuntime.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 495 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AgentScopeDialogueRuntime.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 499 | `ModelGatewayConfig.java:15-21` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 500 | `GuardedModelGateway.java:29-54` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 505 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/ToolFieldPolicy.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 511 | `AgentRequest.java:20-34` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 517 | `DefaultAgentRuntime.java:32-33` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 542 | `scripts/e2e-smoke.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 542 | `scripts/smoke-rdmp.sh` | FILE | 有效 | 路径存在 | 无需处理 |
| 604 | `echannel-agent-app/src/main/resources/static/index.html` | FILE | 有效 | 路径存在 | 无需处理 |
| 611 | `App.vue:45` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 632 | `scripts/e2e-smoke.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 632 | `scripts/smoke-rdmp.sh` | FILE | 有效 | 路径存在 | 无需处理 |
| 642 | `datasource.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 651 | `client.ts:34` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 665 | `scripts/demo-up.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 665 | `scripts/demo-up.sh` | FILE | 有效 | 路径存在 | 无需处理 |
| 666 | `02_dict_init.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 666 | `03_dict_item_version.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 666 | `04_requirement_project_id_nullable.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 666 | `scripts/mysql/01_schema.sql` | FILE | 有效 | 路径存在 | 无需处理 |
| 667 | `echannel-agent-common/src/main/resources/config/logback-common.xml` | FILE | 有效 | 路径存在 | 无需处理 |
| 667 | `echannel-agent-common/src/main/resources/config/logging.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 686 | `DefaultDataClassifier.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 686 | `DefaultMasker.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 686 | `echannel-agent-app/src/main/java/com/nxch/agent/app/controller/ChatController.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 686 | `echannel-agent-core/src/main/java/com/nxch/agent/core/guard/DefaultGatekeeper.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 686 | `echannel-agent-core/src/main/java/com/nxch/agent/core/model/GuardedModelGateway.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 686 | `scripts/e2e-smoke.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 686 | `Slf4jAuditLogger.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 687 | `AgnesRawModelGateway.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 687 | `application-newland.yml` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 687 | `DashScopeRawModelGateway.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 687 | `echannel-agent-app/src/main/resources/application.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 687 | `echannel-agent-core/src/main/java/com/nxch/agent/core/model/NewlandRawModelGateway.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 687 | `MockRawModelGateway.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 687 | `OllamaRawModelGateway.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 688 | `echannel-agent-core/src/main/java/com/nxch/agent/core/tool/impl/ReadConfigSnapshotTool.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 688 | `echannel-agent-core/src/main/java/com/nxch/agent/core/tool/impl/SummarizeLogTool.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 688 | `echannel-agent-core/src/main/java/com/nxch/agent/core/tool/ToolRegistry.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 688 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RequirementApproveTool.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 688 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RequirementCreateTool.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 688 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RequirementQueryTool.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 688 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RequirementRejectTool.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 689 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AgentScopeDialogueRuntime.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 689 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AuthorizingAgentTool.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 689 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RdmpClient.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 689 | `openspec/specs/rdmp-dialogue-tool-calling/spec.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 690 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/DialogueExchange.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 690 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/DialogueSlots.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 690 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/RdmpClient.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 690 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/rdmp/ToolFieldPolicy.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 690 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/session/RedisSessionStore.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 690 | `openspec/specs/agent-dialogue-memory-reasoning/spec.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 691 | `AgentRuntime.java:5-12` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 691 | `DefaultAgentRuntime.java:17-20` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 691 | `pom.xml` | FILE | 有效 | 路径存在 | 无需处理 |
| 692 | `echannel-agent-app/src/main/java/com/nxch/agent/app/dto/ChatResponse.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 692 | `echannel-agent-core/src/main/java/com/nxch/agent/core/runtime/AgentReply.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 692 | `echannel-agent-core/src/main/java/com/nxch/agent/core/runtime/Clarification.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 692 | `echannel-agent-core/src/main/java/com/nxch/agent/core/runtime/TurnStatus.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 692 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/AgentScopeDialogueRuntime.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 692 | `echannel-agent-runtime/src/main/java/com/nxch/agent/runtime/dialogue/UserFacingText.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 692 | `openspec/specs/chat-response-traceability/spec.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 693 | `docs/rdmp-deliverables/11.需求平台管理_浏览器测试执行报告.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 693 | `echannel-agent-rdmp/src/main/java/com/nxch/agent/rdmp/service/*.java` | FILE_WILD | 免检（通配/占位） | 通配符、花括号枚举或 <占位符>，非可核对单一路径 | 免检 |
| 693 | `scripts/smoke-rdmp.sh` | FILE | 有效 | 路径存在 | 无需处理 |
| 693 | `web/*Controller.java` | FILE_WILD | 免检（通配/占位） | 通配符、花括号枚举或 <占位符>，非可核对单一路径 | 免检 |
| 694 | `openspec/changes/remove-p3-task-package` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 695 | `echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/config/GatewayCorsConfig.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 695 | `echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/filter/TraceHeaderFilter.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 695 | `echannel-agent-gateway/src/main/resources/application.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 696 | `echannel-agent-web/src/App.vue` | FILE | 有效 | 路径存在 | 无需处理 |
| 696 | `GatewayRoutesController.java` | FILE | 免检（已注明删除） | 同句已写「已删除」 | 免检 |
| 696 | `openspec/specs/gateway-rate-limit/spec.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 697 | `echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/config/GatewayProps.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 697 | `echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/filter/RateLimitFilter.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 697 | `echannel-agent-gateway/src/main/resources/application.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 697 | `echannel-agent-gateway/src/test/java/com/nxch/agent/gateway/ratelimit/RateLimitFilterTest.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 697 | `echannel-agent-gateway/src/test/java/com/nxch/agent/gateway/ratelimit/TokenBucketTest.java` | FILE | 有效 | 路径存在 | 无需处理 |
| 697 | `openspec/specs/gateway-rate-limit/spec.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 698 | `echannel-agent-web/src/api/client.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 698 | `echannel-agent-web/src/api/http.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 698 | `echannel-agent-web/src/api/rdmp.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 698 | `echannel-agent-web/src/App.vue` | FILE | 有效 | 路径存在 | 无需处理 |
| 698 | `echannel-agent-web/src/components/ChatPanel.vue` | FILE | 有效 | 路径存在 | 无需处理 |
| 698 | `echannel-agent-web/src/views/*.vue` | FILE_WILD | 免检（通配/占位） | 通配符、花括号枚举或 <占位符>，非可核对单一路径 | 免检 |
| 698 | `echannel-agent-web/src/views/StatusView.vue` | FILE | 有效 | 路径存在 | 无需处理 |
| 699 | `echannel-agent-web/src/api/client.ts:30-36` | FILE | 有效 | 路径存在 | 无需处理 |
| 699 | `openspec/specs/web-request-timeout/spec.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 700 | `echannel-agent-common/src/main/resources/config/datasource.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 700 | `echannel-agent-common/src/main/resources/config/logback-common.xml` | FILE | 有效 | 路径存在 | 无需处理 |
| 700 | `echannel-agent-common/src/main/resources/config/logging.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 700 | `echannel-agent-common/src/main/resources/config/redis.yml` | FILE | 有效 | 路径存在 | 无需处理 |
| 700 | `LogMasker.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 700 | `MaskingMessageConverter.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 706 | `.sh` | FILE | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 706 | `scripts/e2e-smoke.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 706 | `scripts/e2e-smoke.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 707 | `scripts/smoke-rdmp.sh` | FILE | 有效 | 路径存在 | 无需处理 |
| 707 | `scripts/smoke-rdmp.sh` | FILE | 有效 | 路径存在 | 无需处理 |
| 709 | `14.UAT测试执行报告.md` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 709 | `docs/rdmp-deliverables/11.需求平台管理_浏览器测试执行报告.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 710 | `docs/rdmp-deliverables/14.UAT测试执行报告.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 710 | `NewlandRawModelGateway.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 710 | `RequirementDialogueRuntime.java` | FILE | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 711 | `docs/ARCHITECTURE.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 712 | `echannel-agent-web/src/api/http.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 712 | `openspec/changes/archive/2026-12-22-remove-gateway-view-agent-rate-limit/tasks.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 720 | `openspec/changes/archive/2026-12-22-remove-gateway-view-agent-rate-limit/` | DIR | 有效 | 路径存在 | 无需处理 |
| 721 | `openspec/changes/archive/2026-12-22-chat-rdmp-tool-calling/` | DIR | 有效 | 路径存在 | 无需处理 |
| 722 | `openspec/changes/archive/2026-12-22-agent-dialogue-memory-reasoning/` | DIR | 有效 | 路径存在 | 无需处理 |
| 723 | `openspec/changes/remove-project-management` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 724 | `02_dict_init.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 724 | `04_requirement_project_id_nullable.sql` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 725 | `static/index.html` | FILE | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 726 | `ChatPanel.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 726 | `echannel-agent-web/src/api/rdmp.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 726 | `ProjectsView.vue` | FILE | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 726 | `RequirementsView.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 726 | `store.ts` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 727 | `smoke-rdmp.sh` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 728 | `openspec/changes/archive/2026-12-24-remove-p3-task-package` | DIR | 有效 | 路径存在 | 无需处理 |
| 729 | `app/p3` | DIR | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 729 | `app/web/TaskRunResponse` | DIR | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 731 | `docs/需求平台管理-功能需求文档.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 731 | `docs/ARCHITECTURE.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 731 | `docs/P3-协作框架执行方案.md` | FILE | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 731 | `README.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 731 | `scripts/e2e-smoke.ps1/.sh` | FILE | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 732 | `e2e-smoke.ps1` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 732 | `e2e-smoke.sh` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 732 | `smoke-rdmp.sh` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 733 | `openspec/specs/` | DIR | 有效 | 路径存在 | 无需处理 |
| 734 | `App.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 734 | `ChatPanel.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 734 | `docs/需求平台管理-功能需求文档.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 734 | `echannel-agent-web/src/api/rdmp.ts` | FILE | 有效 | 路径存在 | 无需处理 |
| 734 | `openspec/changes/remove-project-management/specs/rdmp-dialogue-tool-calling/` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 734 | `ProjectsView.vue` | FILE | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 734 | `README.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 734 | `RequirementsView.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 734 | `scripts/demo-up.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 734 | `scripts/mysql/02_dict_init.sql` | FILE | 有效 | 路径存在 | 无需处理 |
| 734 | `scripts/mysql/04_requirement_project_id_nullable.sql` | FILE | 有效 | 路径存在 | 无需处理 |
| 734 | `scripts/smoke-rdmp.sh` | FILE | 有效 | 路径存在 | 无需处理 |
| 734 | `store.ts` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 735 | `spec.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 740 | `client.ts:34` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 740 | `http.ts` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 742 | `DefaultAgentRuntime.java:17-69` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 744 | `RequirementIntentRouter.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 744 | `RequirementIntentRouterTest.java` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 745 | `ChatResponse.java:10-20` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 746 | `LlmToolCallPlanner.java:127-140` | FILE | 免检（已注明移除/并入） | §7 引用说明与同句已声明该类已移除或已并入 | 免检 |
| 747 | `App.vue` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 747 | `App.vue:48-60` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 754 | `.gitlab-ci.yml` | FILE | 免检（缺失断言） | 原文即在断言「无 CI」，路径不存在正是其结论 | 免检 |
| 754 | `.workbuddy/memory/2026-12-13.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 754 | `docs/ARCHITECTURE.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 754 | `docs/rdmp-deliverables/11.需求平台管理_决策记录.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 754 | `package.json` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 754 | `README.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 784 | `smoke-rdmp.sh` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 804 | `smoke-rdmp.sh` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 806 | `docs/ARCHITECTURE.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 806 | `README.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 835 | `openspec/changes/remove-project-management` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 839 | `RequirementDialogueRuntimeTest.java` | FILE | 免检（已注明移除/并入） | §7 引用说明与同句已声明该类已移除或已并入 | 免检 |
| 850 | `AgentScope-Java-落地方案-v2.0.md` | FILE | 免检（已注明悬空引用） | §10.4/附录 A 已声明该文档不在仓库内 | 免检 |
| 850 | `P0-启动清单.md` | FILE | 免检（已注明悬空引用） | §10.4/附录 A 已声明该文档不在仓库内 | 免检 |
| 850 | `README.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 851 | `docs/ARCHITECTURE.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 852 | `docs/需求平台管理-功能需求文档.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 853 | `11.需求平台管理_决策记录.md` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 853 | `docs/rdmp-deliverables/` | DIR | 有效 | 路径存在 | 无需处理 |
| 855 | `openspec/changes/remove-project-management` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 856 | `openspec/changes/archive/2026-12-24-remove-p3-task-package` | DIR | 有效 | 路径存在 | 无需处理 |
| 857 | `docs/AI协作治理框架-实施方案.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 858 | `docs/P3-协作框架执行方案.md` | FILE | 免检（已删文档的历史引用） | 该文档已随 remove-p3-task-package 删除，正文已注明 | 免检 |
| 859 | `docs/需求平台管理_可行性审核报告.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 860 | `docs/项目运行测试方案.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 861 | `openspec/` | DIR | 有效 | 路径存在 | 无需处理 |
| 862 | `scripts/e2e-smoke.ps1` | FILE | 有效 | 路径存在 | 无需处理 |
| 862 | `scripts/smoke-rdmp.sh` | FILE | 有效 | 路径存在 | 无需处理 |
| 863 | `docs/rdmp-deliverables/11.需求平台管理_决策记录.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 869 | `spec.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 871 | `spec.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 881 | `openspec/changes/remove-gateway-view-agent-rate-limit` | DIR | 已归档 | 指向 openspec archive 内历史变更 | 无需处理 |
| 886 | `AgentProperties.java:203` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 892 | `docs/AI协作治理框架-实施方案.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 893 | `docs/P3-协作框架执行方案.md` | FILE | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 894 | `docs/需求平台管理_可行性审核报告.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 895 | `docs/项目运行测试方案.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 896 | `AgentScope-Java-落地方案-v2.0.md` | FILE | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 896 | `P0-启动清单.md` | FILE | 免检（历史段） | 位于修订记录 / §10.2 基线快照 / §10.3 在途状态 / 附录 A，属当时快照 | 免检 |
| 896 | `README.md:5` | FILE | 有效 | 路径存在 | 无需处理 |
| 898 | `docs/需求平台管理-功能需求文档.md:8` | FILE | 有效 | 路径存在 | 无需处理 |
| 899 | `DefaultAgentRuntime.java:26` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 903 | `echannel-agent-core/src/main/java/com/nxch/agent/core/tool/impl/SummarizeLogTool.java:40` | FILE | 有效 | 路径存在 | 无需处理 |
| 905 | `14.UAT测试执行报告.md` | FILE | 有效（唯一命中） | 文件名全仓唯一，可定位 | 无需处理 |
| 905 | `docs/rdmp-deliverables/13.对话式需求管理接口抽取.md` | FILE | 有效 | 路径存在 | 无需处理 |
| 906 | `spec.md` | FILE | 有效 | 路径存在 | 无需处理 |

## 4. 复现方式

```powershell
cd E:\workspace\echannel-agent
pwsh -NoProfile -File logs\_audit.ps1      # 重建索引并输出统计与 logs\_audit.tsv
Import-Csv logs\_audit.tsv -Delimiter "`t" | Where-Object Status -ne "EXISTS"   # 查非有效条目
```

## 5. 遗留与后续

- **行号策略**：本次核「文件是否存在 + 行号是否越界」，不逐段校验行号指向的语句；实测 77 条带行号条目中 5 条越界（`AgentProperties.java:274-285/208-209/203`、`ChatController.java:37-72`、`AdminController.java:99-104`），已在正文标注实际文件行数。其余行号仍是 2026-12 快照，代码一动即漂移；是否整体删除行号留待单独决策。
- **`docs/ARCHITECTURE.md` 章节结构**：仍是 2026-12-12 版（本次只修路径与就地标注下线），未按当前五进程重写章节。
- **`docs/P3-协作框架执行方案.md`**：文件已删，`spec.md` 中 5 处提及保留为历史记录（其中 2 处已在正文注明删除）。


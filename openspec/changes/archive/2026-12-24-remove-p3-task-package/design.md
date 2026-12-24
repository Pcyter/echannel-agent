# Design

## Context

见 `proposal.md` - Why。影响实现的关键现状：

- **app 侧 p3 已从工作区删除但未提交**：`git status` 显示 14 个文件为已暂存删除（`app/p3` 8 类、`app/web/TaskRunResponse`、5 个测试类），说明清理动作已开始，但仓库里仍留着三处活引用：core 的 `TaskPackage`、rdmp 的 `feign` 回调包、两套冒烟脚本第 8 段。
- **`TaskPackage` 已是孤儿**：全仓库检索显示除 rdmp 的 DTO 注释提及外，Java 侧唯一引用在 app/p3（已删），删除它不会引起编译断裂。
- **rdmp 回调是唯一的 OpenFeign 使用者**：`spring-cloud-starter-openfeign` 只被 `rdmp/pom.xml` 引入，`@EnableFeignClients` 只在 `RdmpApplication`，`agent.app.base-url` 只被 `AgentClient` 使用；根 pom 的 Spring Cloud BOM 还被 gateway 使用，不能动。
- **审批触发点是单点**：`RequirementService.transition` 中 `if ("approve".equals(actionCode))` 一处调用 `AgentCallbackService.onApprovedAfterCommit`；构造器注入新增了第 5 个参数，`src/test` 下无手动 `new RequirementService(...)`（已检索）。
- **两个服务的未匹配路由处理不一致**：rdmp 的 `GlobalExceptionHandler` 已有 `NoResourceFoundException → 404 + code=1001`；app 只有兜底 `Exception → 500`，因此删掉入口后 `/api/v1/tasks/run` 当前会返回 **500** 而不是 404，冒烟无法断言「已下线」。

## Goals / Non-Goals

**Goals:**

- 让「P3 任务包」在代码、依赖、配置、脚本、规格、文档六个层面同时消失，且不留下任何可触发的外部调用。
- 审批通过后的行为变成纯本地流转：无网络调用、无附加历史、无额外耗时。
- 下线后的入口给出稳定、可断言的 404，避免 500 噪音。

**Non-Goals:**

- 不重构 app 的异常处理体系，只补一条未匹配路由的 404 映射。
- 不清理数据库历史数据（`CALLBACK` 历史、`REQ_PRIORITY = P3` 字典项均保留）。
- 不回溯修改历史验收/穿测/容量报告与 `.ai-collab` 证据。
- 不改动网关路由（路由按 `/api/agent/**`、`/api/rdmp/**` 前缀匹配，无任务包专有规则）。

## Decisions

### D1 一次性整体下线，不留兼容空壳

保留一个恒返回「已下线」的 `TaskController` 看似平滑，但会让「底座支持多 Agent 任务包」的误解继续存在，也让 rdmp 回调有理由留着。选择整体删除；兼容性只通过 404 语义表达。

**Alternatives**：保留入口 + 返回 `code=1001` 已下线提示——被否，因为无任何外部消费者（仓库内唯一调用方就是 rdmp 自己）。

### D2 删除顺序按「先断调用、再删实现、最后删依赖」

1. `RequirementService`：去掉字段、构造参数与 `approve` 分支调用；
2. 删除 `rdmp/feign/*`（5 类）；
3. `RdmpApplication` 去掉 `@EnableFeignClients` 与相关注释；
4. `rdmp/pom.xml` 去掉 openfeign 依赖；`application.yml` 去掉 `spring.cloud.openfeign` 与 `agent.app.*`；
5. core 删除 `TaskPackage`；
6. 确认 app/p3 的暂存删除已包含在本次提交。

这样每一步都能单独编译，避免出现「删了类、调用还在」的中间态。

### D3 rdmp 回调整体删除，而不是改指其他接口

回调存在的唯一目的就是触发任务包；任务包下线后没有等价目标。审批的产品语义应收敛为「状态推进 + TRANSITION 历史」，与是否有人接活无关。

**Alternatives**：把回调改成「写一条待办/消息」——被否，属于新能力，超出清理范围。

### D4 app 补 `NoResourceFoundException → 404`

在 `app/web/GlobalExceptionHandler` 增加与 rdmp 同构的处理器，返回 HTTP 404、`ApiResponse.fail(404, "接口不存在或已下线。")`。理由：① 让下线断言可写；② 修掉「任何未知路径都 500」的既有缺陷；③ app 的响应码口径本就是「code 与 HTTP 状态一致」（400/403/404/500），不用 rdmp 的 1001-1010 业务码段。

**Alternatives**：不动异常处理、只删映射——被否，冒烟只能断言 500，等于把错误语义固化。

### D5 `CALLBACK` 动作保留为只读历史

不迁移、不清洗历史；`ReqHistory.action` 继续接受该值，只是不再产生新记录。规格里明确「历史回调记录只读兼容」。

### D6 冒烟第 8 段改写而非删除

保留 8 段结构，把「提交任务包并校验 score/evidence」换成「请求已下线入口并断言 404」。`.ps1` 面向 PowerShell 5.1，`Invoke-WebRequest` 遇 404 会抛异常，用 `try/catch` 取 `$_.Exception.Response.StatusCode` 与响应体；`.sh` 用 `curl -s -o body -w "%{http_code}"` 取状态码，不再用 `-f`。

### D7 文档处置：删除 P3 执行方案，规格按版本修订

删除 `docs/P3-协作框架执行方案.md`；`spec.md` 追加 V2.2 变更记录并移除 FR-AG-08、FR-RD-06 及相关条目；`ARCHITECTURE.md` 删 P3 图/章节/扩展点；`README.md` 删接口行、回调说明与多 Agent 能力行；`需求平台管理-功能需求文档.md` 删 FR-03-06 整节与背景引用；`12.需求平台管理_后端网关与Feign技术方案.md` 的落地状态表把 Feign 回标注为「已下线」，网关章节保留。

## Risks / Trade-offs

- **rdmp 构造器签名变化导致测试编译失败** → 已确认 `src/test` 无手动构造 `RequirementService`；实施后跑 `mvn -q -DskipTests compile` 与 `mvn -q test` 双重验证。
- **app 未知路径从 500 变 404 影响前端错误提示** → 前端只调用已声明接口；404 文案走统一错误气泡，属改善而非回归。
- **openfeign 移除后根 BOM 仍有 Cloud 版本** → 无害，gateway 仍依赖同一 BOM；不调整根 pom，避免引入无关变更。
- **文档删除不可逆** → `docs/P3-协作框架执行方案.md` 已入库（git 可回溯），删除只影响工作区；如需留档可从历史恢复。
- **`CALLBACK` 历史与新规格并存** → 规格已声明只读兼容，前端历史时间线无需改动（动作按原样展示）。
- **冒烟脚本 `.sh` 与 `.ps1` 行为不一致** → 两套脚本同一次提交内同步修改，并在验收里分别执行。

## Migration Plan

1. 代码清理（D2 顺序），每步后 `mvn -q -DskipTests compile`。
2. 补 app 404 映射（D4）。
3. 改冒烟脚本（D6），启动 app 跑 `scripts/e2e-smoke.ps1`；rdmp 侧跑 `scripts/smoke-rdmp.sh` 确认审批链无回归。
4. 文档与规格同步（D7），`openspec validate remove-p3-task-package --strict`。
5. 全量 `mvn -q test` + `mvn -q -DskipTests package`，一次性提交（含已暂存的 p3 删除）。

**回滚**：本次无数据库变更；回滚即 `git revert` 该提交，p3 代码、core `TaskPackage`、rdmp 回调、脚本与文档一并恢复。

## Open Questions

（无）

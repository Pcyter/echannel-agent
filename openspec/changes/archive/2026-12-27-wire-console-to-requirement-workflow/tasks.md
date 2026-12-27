# Tasks

## 1. 服务端：审批人纳入流程状态与提交校验

- [x] 1.1 在 `RequirementApprovalGraph` 的键策略工厂里为 `RequirementWorkflowState.REVIEWER` 登记替换策略，使其与其它流程键同等待遇；验证：`RequirementApprovalGraphTest` 新增「审批人随快照持久化」用例——提交携带审批人后从检查点读回该值一致
- [x] 1.2 在 `ApprovalWorkflowService.submit` 的新建分支拒绝空审批人（返回可读中文，不创建检查点、不进入中断）；验证：`RequirementApprovalGraphTest` 新增「提交时未指定审批人」用例，断言 `NEEDS_INPUT` 或失败态且快照不存在
- [x] 1.3 同步 `RequirementWorkflowController.SubmitRequest` 的字段校验与文档说明「新建必须指定审批人」，既有评审模式不受影响；验证：`RequirementWorkflowControllerTest` 中断言新建缺审批人返回可读提示、`mode=existing` 不带审批人仍可提交

## 2. 服务端：决策身份校验（HTTP 与 A2A 两条通道）

- [x] 2.1 `RequirementWorkflowController.decide` 增加 `X-User-Id` 读取并透传，缺失时直接拒绝且不恢复流程；验证：`RequirementWorkflowControllerTest` 新增「决策缺少身份」用例，断言返回拒绝与可读中文、流程状态不变
- [x] 2.2 `ApprovalWorkflowService.decide` 签名增加调用方身份，读取快照审批人并比对，不一致时返回拒绝结果且零写入；验证：`RequirementApprovalGraphTest` 新增「非指定审批人提交批准」用例，断言需求记录与审批记录均未产生
- [x] 2.3 `A2aGraphEndpoint` 的 `decide` 分支把调用方身份透传给服务并复用同一校验；验证：`A2aGraphEndpointTest` 新增「A2A 决策身份不匹配」与「A2A 决策身份匹配」两条用例
- [x] 2.4 回归服务端全量用例，确认 30 余条既有流程用例不因身份要求而失败（需要补齐测试里的身份头）；验证：`mvn -q -pl echannel-agent-graph -am test` 全绿

## 3. 对话链路：新建需求审批人缺省

- [x] 3.1 在 `RequirementCreateTool` / `RdmpClient` 的新建入参组装处，审批人为空时默认取当前操作人；验证：`RequirementCreateToolTest` 新增「未指定审批人自动填充」用例，断言请求体 `reviewer` 等于当前操作人
- [x] 3.2 显式指定审批人时不得被覆盖；验证：`RequirementCreateToolTest` 新增「显式指定审批人」用例
- [x] 3.3 回归对话写通道用例，确认审批人缺省不影响授权与幂等；验证：`mvn -q -pl echannel-agent-runtime -am test -Dtest=RequirementCreateToolTest,AgentScopeDialogueRuntimeTest` 全绿

## 4. 前端：工作流客户端与开关

- [x] 4.1 新增 `src/api/graphWorkflow.ts`：`submitWorkflow` / `getWorkflow` / `decideWorkflow` 三个函数与 `WorkflowView` 类型，基址 `/api/graph/api/v1/workflows/requirements`，请求必须带 `X-User-Id`；验证：`npm run typecheck` 通过，且三个函数的返回类型与后端 `WorkflowView` 字段一一对应
- [x] 4.2 新增构建期开关（如 `VITE_WORKFLOW_WRITE_PATH`），默认关闭；验证：未设置该变量时开关为关闭（页面不发起任何工作流请求），设为 `on` 后新建与评审走工作流
- [x] 4.3 前端生成 `wf-<uuid>` 流程标识的工具函数，并在超时/断线重试时复用同一标识；验证：`npm run typecheck` 通过，且同一会话两次提交使用同一标识（可在控制台日志观察）

## 5. 前端：新建链路与中断审批卡

- [x] 5.1 新增中断审批卡组件（展示分析摘要与审批意见，提供批准/修改/驳回三态，驳回必填原因），交互语言与对话侧中断卡一致；验证：组件在开关开启时可见，三态各自的按钮与必填校验符合规格
- [x] 5.2 改造 `RequirementsView.submitCreate`：开关开启时改走 `submitWorkflow`，按状态表分支处理（`AWAITING_APPROVAL` 关表单弹卡、`NEEDS_INPUT` 高亮缺项、`PERSISTED` 刷新、`REJECTED` 提示、`FAILED` 透出原文）；验证：类型检查通过 + 手工走查六个状态各一次
- [x] 5.3 新建表单的审批人缺省取当前用户并标记必填，避免空审批人被服务端拒绝；验证：打开表单时审批人已填充当前用户，清空后提交被拦
- [ ] 5.4 手工验收新建全链路：提交 → 中断 → 批准 → 列表出现新需求 → `/debug/trace/{workflowId}` 可查到轨迹；验证：浏览器走一遍并在页面深链中打开该流程轨迹

## 6. 前端：既有需求评审切换

- [x] 6.1 改造 `RequirementDrawer.doTransition` 的通过/驳回：开关开启时以 `mode=existing` 提交工作流并二次确认，携带目标需求与版本；验证：类型检查通过 + 手工走查通过/驳回各一次
- [x] 6.2 处理版本过期与状态不可评审：按工作流返回的可读提示展示，不刷新为成功；验证：先用另一标签页修改需求版本，再提交评审，界面提示需复核
- [x] 6.3 开关关闭时保留直连数据面分支，确保回退可用；验证：关闭开关后通过/驳回仍按原方式生效

## 7. 集成验收与说明

- [ ] 7.1 五进程联调（网关、app、runtime、rdmp、graph）跑一次端到端：新建经工作流落库、评审经工作流流转、A2A 决策身份不匹配被拒；验证：`scripts/demo-up.ps1` 起服务后按三条 curl 与一次浏览器操作完成
- [x] 7.2 更新 `docs/ARCHITECTURE.md` 的写路径描述：控制台需求写入经工作流、决策需身份、开关与回退方式；验证：文档中三条描述与当前代码行为一致（逐条对照接口与开关名）
- [x] 7.3 在 `openspec/specs` 归档前确认主规格无残留「所有业务写入唯一归属」这类过强表述；验证：`openspec diff` 或人工检索该表述，确认已被本次增量覆盖

## 8. 预检工具模式收口（联调暴露的问题）

- [x] 8.1 进程内桩实现（`LocalRequirementWorkflowTools`）的既有需求预检不再返回写死的 `REVIEWING + version 1`，改为抛出 `WorkflowToolUnavailableException` 并给出「切 mode=rdmp、确认 RDMP_URL」的可读指引；验证：`LocalRequirementWorkflowToolsTest` 两条用例通过
- [x] 8.2 `RequirementApprovalGraph.reviewPrecheck` 单独捕获该异常并把原因原样写进失败提示，其余异常仍走「需求状态核对暂不可用」兜底，不泄露堆栈；验证：`RequirementApprovalGraphTest` 新增「工具不可用原因回传」与「其他异常走兜底」两条用例
- [x] 8.3 启动时打印需求工具实际生效模式（`WorkflowToolsModeReporter`）：`rdmp` 打 INFO 并带数据面地址，非 rdmp 打 WARN 说明「新建只落内存、既有评审会被拒绝」；验证：启动日志出现该行，`mvn -o -llr -pl echannel-agent-graph -am test` 全绿（83 条）

## Workflow follow-up

- 归档本变更：先把增量规格同步进主规格，再移动目录。
- 归档后复核 `graph-requirement-workflow` 与 `a2a-agent-interop` 的决策身份条款是否与实现一致。

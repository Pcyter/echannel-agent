Feature: RDMP 对话式需求管理（抽取接口 / 对话实现 / 对话查询分析）

  Background:
    Given RdmpApplication 已启动于 8084 且 rdmpdb 存在启用项目 PROJ_A（id=1）
    And AgentApplication 以 local/mock 通道启动于 8081
    And 三个工具 rdmp_requirement_create / rdmp_requirement_approve / rdmp_requirement_query 已注册
    And X-User-Id 取 ToolContext.userId（演示环境软约束）

  # 任务2：对话实现
  Scenario: S1 对话新增需求（合法授权）
    Given 会话 allowedTools 含 rdmp_requirement_create
    When POST /api/v1/chat {input:"新增需求 项目1 标题:登录失败重试 优先级:P1"}
    Then 上游 POST /api/v1/requirements 被调用一次，projectId=1、title=登录失败重试、priority=P1
    And 回复 text 含 reqCode 与 DRAFT，evidence.source 含 rdmp_requirement_create
    And actions 含 needsApproval=false 的执行记录（演示环境已授权）

  Scenario: S2 写工具未授权被默认拒绝
    Given 会话 allowedTools 为空
    When POST /api/v1/chat {input:"新增需求 项目1 标题:x"}
    Then 不调用上游 POST /api/v1/requirements
    And 回复 degraded=true，degradeReason 含 ToolNotAllowed / 授权

  Scenario: S3 对话审批需求（REVIEWING→SCHEDULED）
    Given t_req_requirement 存在 id=I、status=REVIEWING、version=V 且 reviewer=alice
    And 会话 allowedTools 含 rdmp_requirement_approve 且 X-User-Id=alice
    When POST /api/v1/chat {input:"审批需求 id=I 备注:同意"}
    Then 上游 POST /api/v1/requirements/I/transitions 收到 {action:"approve",version:V}
    And 回复 text 含 SCHEDULED；未传 version 时先经 GET /{id} 取回 version

  Scenario: S4 审批人软约束 1008 透传
    Given 需求 reviewer=bob，操作人 X-User-Id=alice
    When 对话发起审批
    Then 上游返回 code=1008，回复 degraded=true 且 evidence 含 1008，不伪造成功

  Scenario: S5 对话查询需求（READ_ONLY 默认放行）
    Given rdmpdb 现有需求 18 条
    When POST /api/v1/chat {input:"查询需求"}
    Then 上游 GET /api/v1/requirements?page=1&size=20 被调用一次
    And 回复 text 含 total 与状态分布，evidence 含查询工具来源与 traceId

  Scenario: S6 查询槽位过滤与钳制
    When 对话输入 "查询需求 状态=DRAFT 每页=500"
    Then 上游收到 status=DRAFT、size=100（钳制），page=1

  Scenario: S7 意图未命中回退通用对话
    When POST /api/v1/chat {input:"分析最近10分钟认证失败的原因"}
    Then 由 DefaultAgentRuntime 处理，返回 mock 模型回答，不调用任何 rdmp 工具

  # 任务1：接口抽取产物
  Scenario: S8 三接口抽取齐全
    Given 打开 api-contract.md 与 docs/rdmp-deliverables/13.对话式需求管理接口抽取.md
    Then 两份文档均含新增(U05)/审批(U09)/查询(U06)的端点、字段、错误码与请求样例

  # 任务3：对话查询分析
  Scenario: S9 真机对话查询并分析
    Given 三进程（gateway/app/rdmp）按 demo-up 口径启动
    When 实际 POST /api/v1/chat {input:"查询需求"} 并保存响应
    Then test-report.md 记录真实响应摘要、状态/优先级分布、证据链与降级路径
    And 分析结论全部来自真实响应，不伪造数据

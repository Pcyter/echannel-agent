Feature: RDMP BE-03 项目管理接口（U01-U04）

  Background:
    Given RdmpApplication 已启动于 8084 且连上 rdmpdb
    And t_req_project 为空（或记录基线）

  Scenario: S1 创建项目闭环
    When POST /api/v1/projects {projectCode:"PROJ_A", name:"渠道一期"} 带 X-User-Id: alice
    Then code=0，data.id>0，status=1
    And 响应 traceId 非空（t_req_project 无操作人列，技术设计 §3.2 口径）

  Scenario: S2 编码重复返回 1004
    Given PROJ_A 已存在
    When POST /api/v1/projects {projectCode:"PROJ_A", name:"重复"}
    Then code=1004

  Scenario: S3 编码格式非法返回 1006
    When POST /api/v1/projects {projectCode:"proj_a", name:"小写"}
    Then code=1006

  Scenario: S4 列表含归档且 id 倒序
    Given 存在启用项目与归档项目各一
    When GET /api/v1/projects
    Then 两项均返回，且按 id 降序

  Scenario: S5 详情统计含 0 值
    Given PROJ_A 下仅有 1 条 DRAFT 需求（手工插入）
    When GET /api/v1/projects/{id}
    Then statusCounts 含全部 8 个状态键，DRAFT=1，CLOSED=0

  Scenario: S6 归档冻结
    Given PROJ_B 启用
    When POST /api/v1/projects/{id}/archive
    Then code=0，status=0

  Scenario: S7 不存在的项目返回 1001
    When GET /api/v1/projects/99999 与 POST /api/v1/projects/99999/archive
    Then 均 code=1001

  Scenario: S8 统计排除已删除需求
    Given PROJ_A 下 1 条 DRAFT 需求被置 deleted=1
    When GET /api/v1/projects/{id}
    Then statusCounts.DRAFT=0

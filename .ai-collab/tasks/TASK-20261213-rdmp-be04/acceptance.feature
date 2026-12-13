Feature: RDMP BE-04 需求创建与当日编号

  Background:
    Given RdmpApplication 已启动于 8084 且连上 rdmpdb
    And 存在启用项目 PROJ_A（id=1）与归档项目 PROJ_ARCH（status=0）
    And 测试前清空 t_req_code_seq 当日行与 t_req_requirement / t_req_history

  Scenario: S1 创建闭环
    When POST /api/v1/requirements {projectId:1, title:"登录失败重试"} 带 X-User-Id: alice
    Then code=0，status=DRAFT，version=1
    And reqCode 形如 REQ-<当日YYYYMMDD>-0001
    And t_req_history 新增 1 条 action=CREATE 且 operator=alice
    And 库中 reporter=alice

  Scenario: S2 当日递增
    Given 当日已建 1 条
    When 再建 1 条
    Then reqCode 尾号 0002

  Scenario: S3 归档项目拦截
    When POST {projectId:归档项目id, title:"x"}
    Then code=1003

  Scenario: S4 项目不存在
    When POST {projectId:99999, title:"x"}
    Then code=1001

  Scenario: S5 非法字典 code
    When POST {projectId:1, title:"x", type:"NOT_A_TYPE"}
    Then code=1006

  Scenario: S6 标题缺失
    When POST {projectId:1}
    Then code=1006

  Scenario: S7 序列行缺失时自动补行
    Given 删除 t_req_code_seq 当日行
    When 创建需求
    Then 成功且尾号 0001，t_req_code_seq 当日行存在

  Scenario: S8 跨天隔离（结构性验证）
    Given 直接向 t_req_code_seq 插入昨日行 (昨日, 5)
    When 查询该行 seq
    Then 昨日行不受当日取号影响（主键=日期天然隔离；不做时间穿越真机验证）

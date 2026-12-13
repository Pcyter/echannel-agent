Feature: RDMP BE-05 需求编辑/分页/详情

  Background:
    Given RdmpApplication 已启动且库中有 PROJ_A 启用项目
    And 已创建需求 R1（DRAFT, version=1, type=FEATURE, priority=P2）

  Scenario: S1 编辑字段级留痕
    When PUT /{R1} {version:1, title:"新标题", priority:"P1"} 带 X-User-Id: bob
    Then code=0，version=2
    And t_req_history 新增 2 条 UPDATE（field=title/priority），priority 的 new_value 为 code "P1"
    And updated_by=bob

  Scenario: S2 乐观锁冲突
    Given R1 version 已为 2
    When PUT /{R1} {version:1, title:"旧版本"}
    Then code=1005

  Scenario: S3 终态禁编辑
    Given R2 状态被置为 CLOSED（SQL 直改）
    When PUT /{R2} {version:1, title:"x"}
    Then code=1007

  Scenario: S4 分页过滤
    Given 3 条需求（2 条 DRAFT 含标题"登录"，1 条 DEVELOPING）
    When GET /?status=DRAFT&keyword=登录&page=1&size=10
    Then records 恰 2 条，total=2，按 id 倒序

  Scenario: S5 分页参数边界
    When GET /?size=500
    Then size 被钳制为 100
    When GET /?page=0&size=0
    Then page=1 且 size=20（默认值）

  Scenario: S6 详情字典翻译
    When GET /{R1}（type=DEFECT 场景数据）
    Then 返回 type=DEFECT 与 typeLabel=缺陷、typeColor=danger；statusLabel 同理

  Scenario: S7 字典校验
    When PUT /{R1} {version:2, type:"NOT_A_TYPE"}
    Then code=1006

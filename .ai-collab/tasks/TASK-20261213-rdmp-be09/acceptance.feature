Feature: RDMP BE-09 历史查询

  Scenario: S1 四类动作齐全且倒序
    Given 需求经历过 CREATE/UPDATE/TRANSITION/COMMENT
    When GET /{id}/history
    Then 四类 action 均出现，按 created_at DESC（同毫秒 id DESC）

  Scenario: S2 逻辑删除后历史保留
    Given 需求被置 deleted=1
    When GET /{id}/history
    Then 历史仍返回（ADR-20261213-09）

  Scenario: S3 无历史返回空列表
    When GET /{不存在无历史id}/history
    Then code=0，records=[]

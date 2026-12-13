Feature: RDMP BE-08 评论模块

  Background:
    Given 应用已启动，存在需求 R1（任意状态）

  Scenario: S1 发表评论
    When POST /{R1}/comments {content:"first comment"} 带 X-User-Id: alice
    Then code=0，author=alice，列表可见
    And t_req_history 新增 1 条 action=COMMENT 且 operator=alice

  Scenario: S2 空评论拦截
    When POST {content:""}
    Then code=1006

  Scenario: S3 超长拦截
    When POST {content: 2001 字符}
    Then code=1006

  Scenario: S4 正序
    Given 3 条评论按时间先后插入
    When GET /{R1}/comments
    Then 按 created_at ASC 返回

  Scenario: S5 终态与归档项目可评论
    Given R2 状态 CLOSED 且项目已归档
    When POST /{R2}/comments
    Then code=0

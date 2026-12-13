Feature: RDMP BE-10 状态统计

  Scenario: S1 按项目统计含 0 值
    Given 项目下 2 条 DRAFT、1 条 DEVELOPING
    When GET /stats?projectId={id}
    Then DRAFT=2，DEVELOPING=1，其余 6 状态=0

  Scenario: S2 全局统计
    When GET /stats（不带 projectId）
    Then 返回全部需求的状态计数（跨项目合并）

  Scenario: S3 与 U03 口径一致
    When 同一项目分别调 /stats?projectId= 与 /projects/{id}
    Then 两处 statusCounts 相等

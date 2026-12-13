Feature: RDMP BE-11 字典管理

  Background:
    Given 应用已启动，字典 4 类已初始化

  Scenario: S1 类型列表
    When GET /types
    Then 返回 4 个启用类型，按 id 升序

  Scenario: S2 字典项查询排序
    When GET /REQ_TYPE/items
    Then 4 项按 sort 升序（FEATURE→TECH）

  Scenario: S3 新增与唯一校验
    When POST {dictType:REQ_TYPE, itemCode:PERF, itemLabel:性能}
    Then code=0；再 POST 同 code → 1010
    And GET /REQ_TYPE/items 含 PERF

  Scenario: S4 编辑与乐观锁
    When PUT /items/{id} {version:1, itemLabel:性能优化}
    Then code=0，label 变更，version=2
    And 再用 version=1 → 1005；改 code 的请求被忽略（code 不变）

  Scenario: S5 引用禁删
    When DELETE DEFECT 项（需求表有 type=DEFECT）
    Then 1009
    When DELETE 无引用的 PERF 项
    Then code=0，O02 不再返回

  Scenario: S6 历史引用禁删
    Given 某需求 priority 曾为 P3（历史有记录）后改为 P2
    When DELETE P3 项
    Then 1009（历史表 old_value 命中）

  Scenario: S7 类型不存在
    When GET /NO_SUCH/items 与 POST {dictType:NO_SUCH,...}
    Then 均 1001

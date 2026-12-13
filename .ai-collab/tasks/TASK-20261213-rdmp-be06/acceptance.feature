Feature: RDMP BE-06/07 状态流转与审批软约束

  Background:
    Given 应用已启动，PROJ_A 启用，需求默认 DRAFT/version=1
    And 需求 reviewer=user_reviewer、reporter=user_reporter（SQL 预置）

  Scenario: S1 全链路流转
    When 依次 submit_review→approve(reviewer)→start_dev→accept→close
    Then 状态逐步推进至 CLOSED，5 条 TRANSITION 历史，accept 后 accept_date=当日

  Scenario: S2 非法流转
    When DRAFT 直接 accept
    Then code=1002，状态不变

  Scenario: S3 打回重提
    When REVIEWING → reject(reviewer) → rework → submit_review
    Then 回到 REVIEWING，历史完整

  Scenario: S4 取消支线
    When SCHEDULED → cancel
    Then CANCELLED 终态

  Scenario: S5 终态流转拦截
    When CLOSED → cancel
    Then code=1002

  Scenario: S6 归档项目拦截
    Given 需求所属项目被归档
    When submit_review
    Then code=1003

  Scenario: S7 越权审批
    When REVIEWING，reviewer=user_reviewer，user_other 调 approve
    Then code=1008，无 TRANSITION 历史

  Scenario: S8 reviewer 空兜底
    Given reviewer 为空，reporter=user_reporter
    When user_reporter 调 approve
    Then code=1008（防自审）；user_other 调 approve 则成功

  Scenario: S9 流转乐观锁
    When REVIEWING version=1 两请求并发 approve
    Then 1 成功 1 个 1005

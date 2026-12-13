Feature: RDMP BE-12 单测与冒烟

  Scenario: S1 单测通过
    When mvn -pl echannel-agent-rdmp test
    Then 全部通过，退出码 0

  Scenario: S2 状态机单测覆盖
    Then TransitionAction 8 动作起始/目标/终态/审批约束/写日期断言全覆盖

  Scenario: S3 控制器异常映射
    Then BizException(1001)→404+body.code、(1004/1006/1008)→400、校验失败→1006

  Scenario: S4 冒烟脚本
    Given 8084 在线
    When bash scripts/smoke-rdmp.sh
    Then 主链各步 code=0 且断言通过，脚本退出码 0

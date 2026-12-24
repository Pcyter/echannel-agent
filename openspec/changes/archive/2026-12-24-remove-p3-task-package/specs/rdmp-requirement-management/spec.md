# Spec Delta

## ADDED Requirements

### Requirement: 审批通过与外部任务分发解耦

系统在需求审批通过（REVIEWING→SCHEDULED）后 SHALL NOT 向任何外部服务发起任务分发调用；审批事务 MUST 只完成状态流转与 TRANSITION 历史写入，MUST NOT 因外部系统可用性产生额外等待、失败或附加历史记录。

#### Scenario: 审批通过只落流转

- **GIVEN** 一条处于 REVIEWING 的需求且操作人满足审批人约束
- **WHEN** 执行 `approve` 动作
- **THEN** 接口返回成功码 0，需求状态为 SCHEDULED，`version` 递增，历史新增一条 TRANSITION 记录

#### Scenario: 不再产生回调历史备注

- **WHEN** 任意需求审批通过
- **THEN** 该需求历史中不新增 `CALLBACK` 动作记录，服务日志中不出现对外任务分发请求

#### Scenario: 下游不可达不影响审批

- **GIVEN** Agent 服务完全不可达
- **WHEN** 执行 `approve` 动作
- **THEN** 审批仍在正常耗时内成功返回 SCHEDULED，不出现超时提示、降级备注或异常响应

### Requirement: 历史回调记录只读兼容

系统 SHALL 保留已有 `CALLBACK` 历史记录的可读性，MUST NOT 因该能力下线而删除或改写历史数据；历史列表与详情 SHALL 继续按原样展示该动作、备注与操作人。

#### Scenario: 旧回调记录仍可查看

- **GIVEN** 某需求在功能下线前已写入一条 `CALLBACK` 历史
- **WHEN** 查询该需求详情与历史
- **THEN** 该条记录照常返回，动作、备注与操作人保持不变

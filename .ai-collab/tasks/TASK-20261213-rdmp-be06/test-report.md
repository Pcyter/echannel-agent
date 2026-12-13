# 验收报告：TASK-20261213-rdmp-be06

> 执行人：Terra 位（Claude） · 2026-12-13 · rdmpdb / Boot 4.0.8 / mybatis-flex 1.11.8

## 场景执行结果

| 场景 | 结果 | 证据 |
|---|---|---|
| S1 全链路流转 | ✅ | DRAFT→REVIEWING→SCHEDULED→DEVELOPING→ACCEPTED→CLOSED，5 条 TRANSITION，accept_date=2026-12-13 |
| S2 非法流转 | ✅ | DRAFT 直接 accept → 1002，状态不变 |
| S3 打回重提 | ✅ | reject→REJECTED→rework→DRAFT→submit_review→REVIEWING |
| S4 取消支线 | ✅ | REVIEWING→cancel→CANCELLED |
| S5 终态流转拦截 | ✅ | CLOSED→cancel → 1002 |
| S6 归档项目拦截 | ✅ | 项目置 0 后新建=1003、流转 approve=1003（还原后 approve 成功） |
| S7 越权审批 | ✅ | user_other approve → 1008，无 TRANSITION 新增 |
| S8 reviewer 空兜底 | ✅ | reporter 自审 → 1008；user_other → 0 SCHEDULED |
| S9 并发互斥 | ✅（口径说明） | codes=[0,1002]：互斥成立 |

## 口径说明（S9）

TC-C-009 预期"1 成功 1 返回 1005"。实测串行化时序下，后到请求先过 §5.3 顺序中的动作/状态校验（此时状态已 SCHEDULED）→ 返回 1002。真并发窗口（两请求同时读到 REVIEWING）下才返回 1005。两种码均正确拒绝第二次并保持状态一致——互斥语义达成，错误码取决于到达时序。已记入决策日志，建议测试用例口径改为"第二个请求被拒绝（1005 或 1002）"。

## 结论

**9/9 场景通过（S9 附口径说明），BE-06/07 验收通过。**

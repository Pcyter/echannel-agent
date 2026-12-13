# 验收报告：TASK-20261213-rdmp-be08

> Terra 位 · 2026-12-13 · rdmpdb

| 场景 | 结果 | 证据 |
|---|---|---|
| S1 发表评论 | ✅ | code=0，author=alice；COMMENT 历史 +1（operator=alice） |
| S2 空评论 | ✅ | 1006 |
| S3 超长 2001 字符 | ✅ | 1006（--data-binary 绕 GBK） |
| S4 正序 | ✅ | [first comment, second, third] |
| S5 终态+归档项目可评论 | ✅ | CLOSED 需求+项目 status=0 → code=0 |

**5/5 通过，BE-08 验收通过。**

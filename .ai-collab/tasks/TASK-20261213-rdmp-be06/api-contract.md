# 接口契约：RDMP 状态流转（U09）

| 字段 | 值 |
|---|---|
| 域前缀 | `/api/v1/requirements/{id}/transitions` |
| 后端 Provider | `rdmp.web.RequirementController.transition` + `RequirementService.transition` |
| 数据存储 | t_req_requirement（status/version/accept_date）+ t_req_history（TRANSITION） |
| 前端文件 | FE-06 接入 |

## 端点清单

| 编号 | 方法 | 路径 | 用途 | 请求 | 响应 |
|---|---|---|---|---|---|
| U09 | POST | `/{id}/transitions` | 状态流转 | Body `{action, remark?, version}` | `RequirementView`（新状态） |

## 动作表（§5.1，8 个）

| action | from | to | 约束 |
|---|---|---|---|
| submit_review | DRAFT | REVIEWING | — |
| approve | REVIEWING | SCHEDULED | reviewer 软约束 1008 |
| reject | REVIEWING | REJECTED | reviewer 软约束 1008 |
| rework | REJECTED | DRAFT | — |
| start_dev | SCHEDULED | DEVELOPING | — |
| accept | DEVELOPING | ACCEPTED | 写 accept_date=当日(Asia/Shanghai) |
| close | ACCEPTED | CLOSED | 业务称"归档" |
| cancel | 任一非终态 | CANCELLED | — |

## 高风险口径

- [x] **相似实体区分**：仅 t_req_requirement.status；项目归档拦截是 t_req_project.status=0
- [x] **查询条件白名单**：不适用
- [x] **格式口径**：accept_date 为 Asia/Shanghai 当日 DATE
- [x] **脱敏字段**：无
- [x] **写入语义**：校验链 1001→1002(终态禁流转)→1003(项目归档)→1002(动作/起始态)→1008(approve/reject)→1005(version)；通过后同事务更新 + 写 TRANSITION 历史（field=status，old/new 存状态 code，remark，operator）
- [x] **幂等与重试**：非幂等；重复提交同 version 第二次 1005
- [x] **主键来源**：路径 id
- [x] **响应包装**：ApiResponse 统一

## 未迁移能力

无。

## 调用样例

```bash
curl -X POST http://localhost:8084/api/v1/requirements/10/transitions \
  -H "Content-Type: application/json" -H "X-User-Id: alice" \
  -d '{"action":"submit_review","version":1}'
```

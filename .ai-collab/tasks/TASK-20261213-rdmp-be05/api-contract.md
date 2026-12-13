# 接口契约：RDMP 需求查询与编辑（U06-U08）

| 字段 | 值 |
|---|---|
| 域前缀 | `/api/v1/requirements` |
| 后端 Provider | `rdmp.web.RequirementController` + `RequirementService` |
| 数据存储 | rdmpdb.t_req_requirement（读写）/ t_req_history（UPDATE diff）/ t_sys_dict_item（翻译） |
| 前端文件 | FE-04/FE-05 接入 |

## 端点清单

| 编号 | 方法 | 路径 | 用途 | 请求 | 响应 |
|---|---|---|---|---|---|
| U06 | GET | `/?projectId&status&priority&type&keyword&page&size` | 分页过滤 | Query | `PageResult{total,page,size,records}` |
| U07 | GET | `/{id}` | 详情（字典翻译+version） | 路径 | `RequirementDetail` |
| U08 | PUT | `/{id}` | 编辑（diff+乐观锁） | Body `UpdateRequirementRequest{version,...}` | `RequirementView` |

## 字段与口径

| 字段 | 类型 | 查询条件 | 约束 |
|---|---|---|---|
| projectId | long | eq | — |
| status | string | eq | 需求状态枚举 |
| priority/type | string | eq | 字典 code |
| keyword | string | like（title） | — |
| page/size | int | — | page≥1 默认 1；size≤100 默认 20 |
| version | int | — | 编辑必传；不匹配 1005 |
| 编辑白名单 | — | — | title/description/type/priority/owner/reviewer/expectDate；字典 code 变更需过字典校验 1006 |

## 高风险口径

- [x] **相似实体区分**：仅 t_req_requirement
- [x] **查询条件白名单**：projectId/status/priority/type/keyword 五项，其余忽略
- [x] **格式口径**：expectDate ISO；时间序列化全局口径
- [x] **脱敏字段**：无
- [x] **写入语义**：白名单字段 diff 更新；终态（CLOSED/CANCELLED）→1007；version 不匹配→1005；不存在→1001
- [x] **幂等与重试**：重复提交同一编辑第二次报 1005（version 已前进）
- [x] **主键来源**：路径 id
- [x] **响应包装**：ApiResponse 统一

## 未迁移能力

| 能力 | 原因 | 处理 |
|---|---|---|
| 删除（B05） | P2 | 不暴露 |

## 调用样例

```bash
curl "http://localhost:8084/api/v1/requirements?status=DRAFT&keyword=登录&page=1&size=10"
curl -X PUT http://localhost:8084/api/v1/requirements/3 -H "Content-Type: application/json" \
  -H "X-User-Id: bob" -d '{"version":1,"title":"新标题","priority":"P1"}'
```

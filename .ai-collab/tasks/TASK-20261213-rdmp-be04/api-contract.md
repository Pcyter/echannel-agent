# 接口契约：RDMP 需求创建（U05）

| 字段 | 值 |
|---|---|
| 域前缀 | `/api/v1/requirements` |
| 后端 Provider | `rdmp.web.RequirementController.create` + `rdmp.service.RequirementService` + `CodeSeqGenerator` |
| 数据存储 | rdmpdb.t_req_requirement（写）/ t_req_code_seq（取号）/ t_req_history（CREATE 留痕） |
| 前端文件 | 网关 `/api/rdmp/api/v1/requirements`（FE-04 接入） |

## 端点清单

| 编号 | 方法 | 路径 | 用途 | 请求 | 响应 | 鉴权/加密 |
|---|---|---|---|---|---|---|
| U05 | POST | `/api/v1/requirements` | 创建需求 | Body `CreateRequirementRequest` | `RequirementView`（DRAFT + 编号） | 无 |

## 字段与口径

| 字段 | 类型 | 查询条件 | 约束 |
|---|---|---|---|
| projectId | long | — | 必填；项目须存在（1001）且启用（1003） |
| title | string | — | 必填 ≤200 |
| description | string | — | 选填 TEXT |
| type | string | — | REQ_TYPE 字典启用项 code，缺省 FEATURE；非法 1006 |
| priority | string | — | REQ_PRIORITY 字典启用项 code，缺省 P2；非法 1006 |
| owner/reviewer | string | — | 选填 ≤64 |
| expectDate | date | — | 选填 yyyy-MM-dd |
| reporter | string | — | **后端取 X-User-Id**，请求体不收（BR-08） |
| reqCode | string | — | `REQ-YYYYMMDD-XXXX`，当日自增跨天重置（Asia/Shanghai） |
| status/version | — | — | 固定 DRAFT / 1 |

## 高风险口径（逐条核对）

- [x] **相似实体区分**：写 t_req_requirement；编号来自 t_req_code_seq（按日隔离），不与 req_code 混淆
- [x] **查询条件白名单**：不适用（纯写入）
- [x] **格式口径**：编号日期取 Asia/Shanghai 当天；expectDate ISO 日期
- [x] **脱敏字段**：无
- [x] **写入语义**：纯 insert；同事务写 CREATE 历史（action=CREATE，operator=X-User-Id）
- [x] **幂等与重试**：无幂等键（BR-09），重复提交产生两条需求；取号 uk 冲突重试 ≤3 次
- [x] **主键来源**：后端生成
- [x] **响应包装**：`ApiResponse<RequirementView>`

## 未迁移能力

| 能力 | 原因 | 前端/调用方处理 |
|---|---|---|
| 删除需求（B05） | P2 延期 | 不暴露 |

## 调用样例

```bash
curl -X POST http://localhost:8084/api/v1/requirements -H "Content-Type: application/json" \
  -H "X-User-Id: alice" -d '{"projectId":1,"title":"登录失败重试"}'
# {"code":0,...,"data":{"id":3,"reqCode":"REQ-20261213-0001","status":"DRAFT",...}}
```

# 接口契约：RDMP 项目管理（U01-U04）

| 字段 | 值 |
|---|---|
| 域前缀 | `/api/v1/projects` |
| 后端 Provider | `rdmp.web.ProjectController` + `rdmp.service.ProjectService` |
| 数据存储 | rdmpdb.t_req_project（读 t_req_requirement 做统计） |
| 前端文件 | 网关 `/api/rdmp/api/v1/projects`（FE-08 接入） |

## 端点清单

| 编号 | 方法 | 路径 | 用途 | 请求 | 响应 | 鉴权/加密 |
|---|---|---|---|---|---|---|
| U01 | POST | `/api/v1/projects` | 创建项目 | Body `{projectCode,name,description?,owner?}` | `ProjectView`（含 id,status=1） | 无 |
| U02 | GET | `/api/v1/projects` | 列表（含归档） | 无 | `List<ProjectView>`，id 倒序 | 无 |
| U03 | GET | `/api/v1/projects/{id}` | 详情+统计 | 路径参数 | `ProjectDetail`（statusCounts 8 状态全键含 0） | 无 |
| U04 | POST | `/api/v1/projects/{id}/archive` | 归档冻结 | 路径参数 | `ProjectView`（status=0） | 无 |

## 字段与口径

| 字段 | 类型 | 查询条件 | 约束 |
|---|---|---|---|
| projectCode | string | — | `^[A-Z0-9-]{1,32}$`，库内唯一；重复 1004（A01） |
| name | string | — | 必填 ≤128 |
| status | int | — | 1 启用 / 0 归档；PROJECT_STATUS 字典翻译在前端 |
| statusCounts | map<string,int> | — | 仅统计未删除需求；DRAFT..CANCELLED 8 键全含（A03） |

## 高风险口径（逐条核对）

- [x] **相似实体区分**：本域仅 t_req_project；status 是 TINYINT（1/0），与需求 status（VARCHAR 枚举）不同源，统计键为需求枚举
- [x] **查询条件白名单**：U02 无过滤条件（A02 口径：返回启用+归档全量）
- [x] **格式口径**：时间 `yyyy-MM-dd HH:mm:ss.SSS`（Jackson 全局）；status 数字
- [x] **脱敏字段**：无
- [x] **写入语义**：U01 纯 insert；U04 按 id 更新 status，不存在返回 1001；重复归档幂等成功
- [x] **幂等与重试**：U04 幂等；U01 靠 1004 唯一键兜底（BR-09 无幂等键，前端置灰缓解）
- [x] **主键来源**：后端生成
- [x] **响应包装**：`ApiResponse<T>`，前端网关解包

## 未迁移能力

| 能力 | 原因 | 前端/调用方处理 |
|---|---|---|
| 项目编辑/恢复（A05） | P2 延期 | 不暴露入口 |

## 调用样例

```bash
curl -X POST http://localhost:8084/api/v1/projects -H "Content-Type: application/json" \
  -H "X-User-Id: alice" -d '{"projectCode":"PROJ_A","name":"渠道一期"}'
# {"code":0,"message":"ok","data":{"id":1,"projectCode":"PROJ_A",...,"status":1},"traceId":"..."}
```

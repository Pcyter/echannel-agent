# 接口契约：RDMP 状态统计（U12）

| 字段 | 值 |
|---|---|
| 域前缀 | `/api/v1/requirements/stats` |
| 后端 Provider | `rdmp.web.StatsController` + `StatsService`（U03 复用） |
| 数据存储 | t_req_requirement（只读） |
| 前端文件 | FE-04 看板接入 |

## 端点清单
| 编号 | 方法 | 路径 | 用途 | 请求 | 响应 |
|---|---|---|---|---|---|
| U12 | GET | `/stats?projectId=` | 状态统计 | projectId 可选 | `Map<String,Long>` 8 键含 0 |

## 高风险口径
- [x] 相似实体区分：统计对象 t_req_requirement.status（非项目 status）
- [x] 查询条件白名单：仅 projectId（可选）
- [x] 格式口径：Long 计数；[x] 脱敏：无；[x] 写入：只读；[x] 幂等：只读；[x] 主键：—；[x] 包装：ApiResponse

## 调用样例
```bash
curl "http://localhost:8084/api/v1/requirements/stats?projectId=1"
```

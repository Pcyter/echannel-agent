# 接口契约：RDMP 评论（U10）

| 字段 | 值 |
|---|---|
| 域前缀 | `/api/v1/requirements/{id}/comments` |
| 后端 Provider | `rdmp.web.CommentController` + `CommentService` |
| 数据存储 | t_req_comment（写）+ t_req_history（COMMENT） |
| 前端文件 | FE-07 接入 |

## 端点清单

| 编号 | 方法 | 路径 | 用途 | 请求 | 响应 |
|---|---|---|---|---|---|
| U10a | GET | `/{id}/comments` | 评论列表（时间正序） | 无 | `List<CommentView>` |
| U10b | POST | `/{id}/comments` | 发表评论 | Body `{content}` | `CommentView` |

## 字段与口径

| 字段 | 类型 | 约束 |
|---|---|---|
| content | string | 必填 ≤2000（1006） |
| author | string | 后端取 X-User-Id（BR-08），请求体不收 |
| createdAt | datetime | DB 生成，DATETIME(3) |

## 高风险口径

- [x] **相似实体区分**：t_req_comment（评论表）与 t_req_history（COMMENT 动作行）是两处写入，同事务
- [x] **查询条件白名单**：无过滤，按需求全量正序
- [x] **格式口径**：时间全局口径
- [x] **脱敏字段**：无（BR-10 原样存储）
- [x] **写入语义**：需求不存在→1001；不做终态/归档校验（ADR-20261213-08）
- [x] **幂等与重试**：无幂等键，重复提交产生多条
- [x] **主键来源**：后端
- [x] **响应包装**：ApiResponse 统一

## 未迁移能力

| 能力 | 原因 | 处理 |
|---|---|---|
| 删除评论（D03） | P2 | 不暴露 |

## 调用样例

```bash
curl -X POST http://localhost:8084/api/v1/requirements/10/comments \
  -H "Content-Type: application/json" -H "X-User-Id: alice" -d '{"content":"复现步骤见附件"}'
```

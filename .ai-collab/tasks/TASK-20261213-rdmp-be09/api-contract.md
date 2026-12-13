# 接口契约：RDMP 变更历史（U11）

| 字段 | 值 |
|---|---|
| 域前缀 | `/api/v1/requirements/{id}/history` |
| 后端 Provider | `rdmp.web.HistoryController.list` |
| 数据存储 | t_req_history（只读） |
| 前端文件 | FE-07（el-timeline 渲染，枚举 code 前端经字典翻译） |

## 端点清单
| 编号 | 方法 | 路径 | 用途 | 响应 |
|---|---|---|---|---|
| U11 | GET | `/{id}/history` | 变更历史倒序 | `List<HistoryView>` |

## 字段与口径
| 字段 | 类型 | 约束 |
|---|---|---|
| action | string | CREATE/UPDATE/TRANSITION/COMMENT |
| field/oldValue/newValue | string | 枚举存 code（BR-14），前端翻译 |
| remark/operator/createdAt | — | — |

## 高风险口径
- [x] 相似实体区分：t_req_history 追加型，无 deleted 概念
- [x] 查询条件白名单：无过滤全量倒序
- [x] 格式口径：时间全局；同毫秒以 id 二级排序
- [x] 脱敏：无；[x] 写入语义：只读；[x] 幂等：只读；[x] 主键：后端；[x] 包装：ApiResponse

## 调用样例
```bash
curl http://localhost:8084/api/v1/requirements/10/history
```

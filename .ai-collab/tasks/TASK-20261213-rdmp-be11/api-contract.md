# 接口契约：RDMP 字典管理（O01-O05）

| 字段 | 值 |
|---|---|
| 域前缀 | `/api/v1/dicts` |
| 后端 Provider | `rdmp.web.DictController` + `DictService` |
| 数据存储 | t_sys_dict_type / t_sys_dict_item；引用扫描读 t_req_requirement / t_req_history / t_req_project |
| 前端文件 | FE-09（H06 页面） |

## 端点清单
| 编号 | 方法 | 路径 | 用途 | 请求 | 响应 |
|---|---|---|---|---|---|
| O01 | GET | `/types` | 类型列表（启用，id 序） | — | `List<DictTypeView>` |
| O02 | GET | `/{type}/items` | 字典项（启用，sort 升序） | — | `List<DictItemView>` |
| O03 | POST | `/items` | 新增 | Body `{dictType,itemCode,itemLabel,sort?,color?,remark?}` | `DictItemView` |
| O04 | PUT | `/items/{id}` | 编辑（code 不可改） | Body `{version,itemLabel?,sort?,color?,status?,remark?}` | `DictItemView` |
| O05 | DELETE | `/items/{id}` | 删除（引用校验） | — | `null` |

## 字段与口径
| 字段 | 约束 |
|---|---|
| dictType | 必须存在于 t_sys_dict_type 且启用（1001） |
| itemCode | `^[A-Za-z0-9_-]{1,32}$`；同类型唯一（1010） |
| itemLabel | 必填 ≤128 |
| 200 上限 | 同类型全量计数，超出 1006 |
| code 不可改 | 编辑请求不含 itemCode（含也忽略） |
| status | 0 停用后 O02 不再返回，但翻译兜底仍可用 code |

## 高风险口径
- [x] 相似实体区分：t_sys_dict_type（类型）与 t_sys_dict_item（项）两表；dictType 是字符串编码不是 id
- [x] 查询条件白名单：O02 仅路径 type，无其他过滤
- [x] 格式口径：sort 整数升序；[x] 脱敏：无
- [x] 写入语义：O03 纯 insert；O04 按 id+version（0 行 1005）；O05 物理删除，被引用 1009
- [x] 幂等与重试：O03 重复 code 1010（uk 兜底）
- [x] 主键来源：后端
- [x] 响应包装：ApiResponse

## 未迁移能力
| 能力 | 原因 | 处理 |
|---|---|---|
| 字典类型 CRUD | 需求仅 H01 列表 | 不暴露 |

## 调用样例
```bash
curl http://localhost:8084/api/v1/dicts/REQ_TYPE/items
curl -X POST http://localhost:8084/api/v1/dicts/items -H "Content-Type: application/json" \
  -H "X-User-Id: admin" -d '{"dictType":"REQ_TYPE","itemCode":"PERF","itemLabel":"性能"}'
```

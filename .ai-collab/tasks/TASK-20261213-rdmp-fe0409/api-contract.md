# 接口契约：RDMP 前端业务页面消费清单

后端基地址经网关 `/api/rdmp`（fe0103 http 层），文档化接口（详见各后端任务 api-contract）：
- U01-U04 项目：POST/GET /api/v1/projects、GET /api/v1/projects/{id}、POST /{id}/archive
- U05-U08 需求：POST/GET/PUT/GET{id} /api/v1/requirements
- U09 流转：POST /api/v1/requirements/{id}/transitions
- U10 评论：GET/POST /api/v1/requirements/{id}/comments
- U11 历史：GET /api/v1/requirements/{id}/history
- U12 统计：GET /api/v1/requirements/stats?projectId=
- O01-O05 字典：/api/v1/dicts/types、/{type}/items、/items CRUD

## 端点清单
（无新建后端端点，全部消费上述既有接口。）

## 高风险口径
- [x] 相似实体区分：项目 status(0/1) 与需求 status(8 枚举) 不同源
- [x] 查询条件白名单：需求列表仅 projectId/status/priority/type/keyword
- [x] 格式口径：时间全局口径；expectDate yyyy-MM-dd
- [x] 脱敏：无；[x] 写入：编辑/流转必须带 version；[x] 幂等：表单提交置灰
- [x] 主键：后端生成；[x] 包装：http 层已解包，业务拿 data

## 调用样例
```ts
const page = await httpGet<PageResult<RequirementView>>('/api/rdmp/api/v1/requirements?status=DRAFT&page=1&size=20')
```

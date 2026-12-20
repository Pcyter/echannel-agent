# 接口契约：RDMP 对话式需求管理（新增 / 审批 / 查询）

| 字段 | 值 |
|---|---|
| 域前缀（上游 RDMP） | `/api/v1/requirements` |
| 对话入口 | `POST /api/v1/chat`（app :8081，经网关 `/api/agent/api/v1/chat`） |
| 后端 Provider | `rdmp.web.RequirementController` + `rdmp.service.RequirementService`（既有，本期不改） |
| Agent 侧 | `app.rdmp.RdmpClient`（HTTP）+ 三个 `AgentTool` + `RequirementIntentRouter` |
| 数据存储 | rdmpdb.t_req_requirement / t_req_history（只读复用既有写入语义） |

> 本文件即任务1「抽取需求管理功能的新增、审批、查询功能接口」的交付契约。
> 抽取自 `RequirementController.java` / `RequirementDtos.java` / `RequirementService.java` / `TransitionAction.java`。

## 端点清单

### A. 抽取自 RDMP 的既有 REST 接口（本期只读复用）

| 编号 | 方法 | 路径 | 用途 | 请求 | 响应 | 错误码 |
|---|---|---|---|---|---|---|
| U05 新增 | POST | `/api/v1/requirements` | 创建需求 | Body `CreateRequirementRequest` | `RequirementView`（DRAFT+编号） | 1001/1003/1006 |
| U09 审批 | POST | `/api/v1/requirements/{id}/transitions` | 状态流转，`action=approve` 即审批通过 | Body `{action, remark, version}` | `RequirementView`（SCHEDULED） | 1001/1002/1003/1005/1008 |
| U06 查询 | GET | `/api/v1/requirements` | 分页过滤 | Query `projectId/status/priority/type/keyword/page/size` | `PageResult<RequirementView>` | —（size 钳制 ≤100） |
| U07 详情 | GET | `/api/v1/requirements/{id}` | 字典翻译详情 | Path `id` | `RequirementDetail` | 1001 |

### B. 新增的 AgentTool（app 侧，供对话路由调用）

| 工具名 | 权限 | 入参 record | 出参 | 映射上游 |
|---|---|---|---|---|
| `rdmp_requirement_create` | WRITE | `CreateInput(projectId,title,description,type,priority,owner,reviewer,expectDate)` | `ToolResult` | U05 |
| `rdmp_requirement_approve` | WRITE | `ApproveInput(id,remark,version)` | `ToolResult` | U09（action=approve） |
| `rdmp_requirement_query` | READ_ONLY | `QueryInput(projectId,status,priority,type,keyword,page,size)` | `ToolResult` | U06 |

## 字段与口径

| 字段 | 类型 | 适用 | 约束/口径 |
|---|---|---|---|
| projectId | long | 新增/查询 | 新增必填且项目须存在(1001)且启用(1003)；查询可选过滤 |
| title | string | 新增 | 必填 ≤200；查询时 keyword 走 title like |
| description/type/priority | string | 新增 | type 缺省 FEATURE、priority 缺省 P2；非法字典 1006 |
| owner/reviewer | string | 新增 | 选填 ≤64；审批(approve)要求操作人=reviewer（软约束 1008） |
| expectDate | date | 新增 | yyyy-MM-dd |
| reporter | string | 新增 | **后端取 X-User-Id**，请求体不收（BR-08）；对话由 ToolContext.userId 透传 |
| id / reqCode | long/string | 审批/查询 | 审批按 id；reqCode 形如 `REQ-YYYYMMDD-XXXX` |
| action | enum | 审批 | 固定 `approve`（REVIEWING→SCHEDULED） |
| version | int | 审批 | 必填，乐观锁；不匹配 1005 |
| status | string | 查询 | DRAFT/REVIEWING/SCHEDULED/DEVELOPING/ACCEPTED/CLOSED/CANCELLED/REJECTED |

## 高风险口径（逐条核对）

- [x] **相似实体区分**：审批写 t_req_requirement.status；项目归档拦截是 t_req_project.status=0（1003），两者不混
- [x] **查询条件白名单**：query 仅放行 projectId/status/priority/type/keyword/page/size；未知参数忽略，不穿透
- [x] **格式口径**：expectDate ISO 日期；编号日期 Asia/Shanghai；PageResult size 钳制 ≤100
- [x] **脱敏字段**：无敏感字段；RdmpClient 不回写脱敏值
- [x] **写入语义**：新增=纯 insert（同事务写 CREATE 历史，无幂等键）；审批=状态流转（同事务写 TRANSITION 历史，approve 触发异步回调 app）
- [x] **幂等与重试**：新增无幂等键；审批重复提交同 version 第二次 1005
- [x] **响应包装**：上游 `ApiResponse{code,message,data,traceId}`；工具层 code≠0 抛 `ToolException`，由运行时降级为 evidence+建议
- [x] **默认拒绝**：三个工具须经 `ToolRegistry.require(name)` 注册发现；WRITE 工具须在会话 `allowedTools` 显式列出才可调用

## 对话意图映射（确定性规则）

| 意图 | 触发词（含别名） | 必填槽位 | 缺失时行为 |
|---|---|---|---|
| create | 新增/新建/创建/提需求 + 需求 | projectId, title | 返回自然语言追问，不调用工具 |
| approve | 审批/通过/批准 + 需求 | id（或 reqCode）, version | 返回追问；reqCode 时先按 keyword 查询定位 id |
| query | 查询/查/列出/有哪些/看看 + 需求 | 无 | 默认查第一页 20 条 |

## 未迁移能力

| 能力 | 原因 | 调用方处理 |
|---|---|---|
| reject/rework/start_dev/accept/close/cancel 的对话入口 | 本期只要求新增/审批/查询 | 走前端需求页或 REST |
| 删除需求 | 未实现 | 不暴露 |

## 调用样例

```bash
# 任务3：对话查询需求（READ_ONLY，无需 allowedTools）
curl -s -X POST http://localhost:8081/api/v1/chat \
  -H 'Content-Type: application/json' -H 'X-User-Id: alice' \
  -d '{"sessionId":"s-query-1","input":"查询需求"}'

# 对话新增需求（WRITE，须显式授权）
curl -s -X POST http://localhost:8081/api/v1/chat \
  -H 'Content-Type: application/json' -H 'X-User-Id: alice' \
  -d '{"sessionId":"s-create-1","input":"新增需求 项目1 标题:登录失败重试 优先级:P1","allowedTools":["rdmp_requirement_create"]}'
```

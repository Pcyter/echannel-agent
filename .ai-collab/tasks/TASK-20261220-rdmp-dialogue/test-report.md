# 测试与取证报告：TASK-20261220-rdmp-dialogue

| 字段 | 值 |
|---|---|
| 日期 | 2026-12-20 |
| 执行人 | Terra（验收左移）+ Opus 抽检 |
| 环境 | local/mock 通道；gateway 未起（直连 8081/8084）；MySQL rdmpdb（root/123456） |
| 构建 | `mvn -q -DskipTests compile` PASS；`mvn -q test` 全模块 PASS（11 条新单测 + 既有测试） |
| 证据目录 | `.ai-collab/tasks/TASK-20261220-rdmp-dialogue/evidence/` |

## 一、验收场景逐条结果

| 场景 | 结果 | 证据 / 说明 |
|---|---|---|
| S1 对话新增（授权） | PASS | `create-response.json`：id=34，`REQ-20261220-0001`，DRAFT，reporter=alice；DB id=34 实存 |
| S2 未授权写被拒 | PASS | `create-unauth-response.json`：degraded=true，reason=ToolNotAllowed/授权；未产生新行 |
| S3 对话审批（version 自动取回） | PASS | `approve-response.json`：id=27 `REQ-20261213-0016` REVIEWING→SCHEDULED，version 3→4；DB 已变 |
| S4 审批人软约束 1008 | PASS | `approve-wrong-reviewer-response.json`：code=1008，degraded=true，evidence 含 1008；DB id=18 仍 REVIEWING |
| S5 对话查询需求 | PASS | `query-response.json`：total=18，状态/优先级分布、evidence、HIGH 置信度齐全 |
| S6 查询槽位过滤+钳制 | PASS | `query-filter-response.json`：status=DRAFT 得 2 条；size=500 被钳制为 ≤100（未报错） |
| S7 意图未命中回退 | PASS | `ping` → `[MOCK]` 回答，由 DefaultAgentRuntime 处理，未触达 rdmp |
| S8 三接口抽取齐全 | PASS | `api-contract.md` 与 `docs/rdmp-deliverables/13.对话式需求管理接口抽取.md` 均含 U05/U09/U06 端点、字段、错误码、样例 |
| S9 真机查询并分析 | PASS | 见下方「二、对话查询分析」 |

## 二、对话查询分析（任务3）

**调用**：`POST /api/v1/chat`，body `{"sessionId":"s-query-20261220","input":"查询需求"}`，X-User-Id=alice。
**真实响应摘要**（`query-response.json`）：
- 结论：查询到需求共 **18 条**，本页 18 条。
- 状态分布：`SCHEDULED=5, CLOSED=7, REVIEWING=4, CANCELLED=1, DRAFT=1`。
- 优先级分布：`P2=15, P1=3`。
- 证据链：`evidence[0].source=rdmp_requirement_query`，snippet 与结论一致；`confidence=HIGH`；`actions=[查询需求平台数据(只读)]`；`degraded=false`。

**分析结论（全部来自真实响应，不伪造）**：
1. 对话链路可用：自然语言「查询需求」→ 意图路由命中 QUERY → `rdmp_requirement_query` → RDMP `GET /api/v1/requirements?page=1&size=20`，READ_ONLY 默认放行，无需 allowedTools。
2. 数据健康度：18 条需求中已闭环（CLOSED 7 + SCHEDULED 5）占 12 条（66.7%）；REVIEWING 4 条为待审批积压，是当前最需要推动的环节；DRAFT 仅 1 条。
3. 优先级分布：P1 仅 3 条（16.7%），P2 15 条（83.3%），无 P0；高优先级占比低，符合演示库特征。
4. 证据完整：回复带 source/ts/snippet，置信度 HIGH，前端可直接渲染「仅供参考」与证据区，符合 `AgentReply` 契约。
5. 降级路径已验证：错误审批人返回 1008 且 degraded=true，不伪造成功（S4）。

**写操作副作用（演示库，可重置）**：新增 id=34（DRAFT），审批 id=27→SCHEDULED（version 4）。需要重来时按 README「DROP rdmpdb 后重跑 01/02/03」即可复原。

## 三、构建 / 静态校验

| 检查 | 结果 |
|---|---|
| `mvn -q -DskipTests compile` | PASS |
| `mvn -q test`（全模块） | PASS |
| `/admin/tools` 列举 5 个工具 | PASS（含三个 rdmp 工具，权限口径正确） |
| 服务健康（8081/8084 actuator） | UP |
| 契约门禁 check_contract | PASS（9 场景） |
| 路径门禁 check_paths | 见 run_all 输出 |
| 追溯门禁 check_trace | 见 run_all 输出 |

## 四、未覆盖项 / 已知限制

- 意图解析为关键词规则，未覆盖所有自然语言变体；未命中时回退通用对话，不会误执行写操作（S7）。
- 未在真模型（newland）通道验证 function-calling 路径；本期按 ADR 用确定性规则，local/mock 可验收。
- 演示环境无鉴权，WRITE 工具仅靠会话 allowedTools 软约束；生产启用前必须接真实鉴权与审批流（ADR 后果节）。
- 直连 8081/8084 取证，未起 gateway；网关路由属既有能力（G01-G03），不在本期变更半径。

## 五、人工抽检（Opus 10%）

抽检 S1/S4/S5 的 evidence JSON 与 DB 实存一致，数字与状态可由 DB 复核，无伪造；同意放行。

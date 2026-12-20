# Sol 自检报告：TASK-20261220-rdmp-dialogue

| 字段 | 值 |
|---|---|
| 日期 | 2026-12-20 |
| 执行人 | Sol |
| 契约来源 | `task.md` + `api-contract.md` + `acceptance.feature` |
| 门禁前置 | `check_contract.py` PASS（9 场景） |

## 一、改动文件清单

| 文件 | 类型 | 说明 |
|---|---|---|
| `app/config/RdmpProperties.java` | 新增 | RDMP base-url / 超时配置 |
| `app/rdmp/RdmpClient.java` | 新增 | HTTP 客户端，code≠0 → ToolException |
| `app/rdmp/RdmpDtos.java` | 新增 | 上游 DTO 镜像（编译零依赖 rdmp） |
| `app/rdmp/RequirementCreateTool.java` | 新增 | WRITE，U05 新增 |
| `app/rdmp/RequirementApproveTool.java` | 新增 | WRITE，U09 审批（version 缺省自动取回） |
| `app/rdmp/RequirementQueryTool.java` | 新增 | READ_ONLY，U06 查询+分布统计 |
| `app/rdmp/RequirementIntent.java` | 新增 | 意图解析结果 |
| `app/rdmp/RequirementIntentRouter.java` | 新增 | 确定性中文意图路由 |
| `app/rdmp/RequirementDialogueRuntime.java` | 新增 | `@Primary` 运行时，未命中回退 DefaultAgentRuntime |
| `app/resources/application.yml` | 修改 | 新增 `agent.rdmp` 配置段 |
| `app/test/.../AgentApplicationTests.java` | 修改 | 工具数断言 2→5，新增三工具名断言 |
| `app/test/.../RequirementIntentRouterTest.java` | 新增 | 意图路由单测 |
| `app/test/.../RequirementDialogueRuntimeTest.java` | 新增 | 运行时六场景单测 |

## 二、自检结果

| 检查项 | 结果 |
|---|---|
| `mvn -q -DskipTests compile` | PASS |
| `mvn -q test`（全模块） | PASS（11 条新单测 + 既有测试） |
| 工具注册：`/admin/tools` | 5 个，三工具权限口径 READ_ONLY/WRITE 正确 |
| 契约成对：接口声明与类型定义同步落文件 | 是 |
| 请求口径按 api-contract.md | 是（projectId/title 必填、version 自动取回、reporter 取 X-User-Id） |
| 默认拒绝：WRITE 工具须 allowedTools 显式授权 | 是（未授权降级，真机验证不写库） |
| 构建产物未手工改动 | 是 |

## 三、契约偏差

无。ADR 中声明的限制（关键词规则、无鉴权软约束）均在契约内，非偏差。

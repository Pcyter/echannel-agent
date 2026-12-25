# 基线证据（slim-code-30 动刀前）

采集时间：2026-12-24，采集环境：本地 Windows（RENXW），`E:\workspace\echannel-agent`，分支 `main`，基线 commit `581c48a`。
采集口径：全部在**未改动业务代码**的前提下采集（仅新增 `scripts/sloc-report.ps1`、两个契约测试类、`docs/code-slimming-manual-checklist.md`）。

## 1. 代码规模（`scripts/sloc-report.ps1`）

| 模块 | 主代码有效行 | 测试有效行 |
| --- | ---: | ---: |
| echannel-agent-app | 2,941 | 1,565 |
| echannel-agent-rdmp | 1,311 | 253 |
| echannel-agent-core | 955 | 247 |
| echannel-agent-model | 730 | 382 |
| echannel-agent-gateway | 378 | 132 |
| echannel-agent-tools | 140 | 0 |
| echannel-agent-config | 112 | 112 |
| echannel-agent-web | 2,951 | 0 |
| **合计** | **9,518** | **2,691** |

含测试合计 12,209。目标：主代码 ≤ 6,650（-30%）。

## 2. 单元测试（`mvn -o -q test`）

- 退出码 0，全绿。
- 首次统计为 41 个报告 / 199 例——其中 5 个报告来自已删除的 p3 任务包（`SupervisorAgentTest` 等），是 `target/` 未清理留下的陈旧 surefire 文件，**不是真实用例**。
- 更正：执行 `mvn -o -q clean test` 后，真实为 **36 个测试类 / 184 例 / 0 失败 / 0 错误**。后续所有"用例数不得低于基线"的判定以 184 为准。
- 本次新增：`com.nxch.agent.app.controller.AdminControllerTest`（6 例）、`com.nxch.agent.rdmp.RequirementApiContractTest`（8 例）。

## 3. 前端构建（`npm run build`）

- 退出码 0，vite 6.4.6，1631 modules transformed，built in 11.89s。
- 产物：`dist/index.html` 0.41 kB、`dist/assets/index-*.css` 376.85 kB（gzip 51.14）、`dist/assets/index-*.js` 1,084.09 kB（gzip 355.13）。
- 提示：单 chunk > 500 kB（既有状况，本次不处理）。

## 4. 端到端冒烟（`scripts/e2e-smoke.ps1`，三进程 local/mock）

前置：`mvn -o -q -DskipTests package` 成功；`scripts/demo-up.ps1 -SkipBuild` 三端口就绪（8080/8081/8084）；MySQL 3306 可用（Redis 未起，local profile 用内存会话，不影响）。

8 段全部通过：

1. `/actuator/health` → `UP`
2. `/api/v1/admin/health/summary` → `env=local, modelProvider=mock, sessionStore=memory, toolCount=5, pendingApprovals=0, guardDefaultClass=L1`
3. `/api/v1/admin/tools` → 5 个工具（`rdmp_requirement_approve`/`rdmp_requirement_create`/`rdmp_requirement_query`/`read_config_snapshot`/`summarize_log`），字段 `name/permission/timeoutSeconds/maxResultBytes/description`
4. `/api/v1/admin/model/ping` → `model=mock, degraded=false`
5. `/api/v1/chat` 手机号 → 回显脱敏为 `138****5678`，`degraded=false`
6. `/api/v1/chat` 含 `secret_key` → `degraded=true`，`degradeReason=内容被安全拦截`，回答带「追踪号」
7. 审批往返：创建 `MEDIUM` 审批 → `state=APPROVED`，`decidedBy=smoke`
8. `/api/v1/tasks/run` → HTTP 404，`code=404`（已下线入口）

冒烟结束输出 `smoke passed`。三进程随后用 `demo-up.ps1 -Stop` 正常停止。

## 5. 复核方式

后续每批（B1~B5）完成后按同样四条复跑：`scripts/sloc-report.ps1`、`mvn -o -q test`、`npm run build`、`scripts/e2e-smoke.ps1`，与本节数字对比。任一项退化即当批回滚。

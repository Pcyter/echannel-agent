# 任务卡：摘除前端网关查看功能 + Agent 全局限流 + 前端请求超时

| 字段 | 值 |
|---|---|
| task_id | TASK-20261220-gateway-cleanup-ratelimit |
| 日期 | 2026-12-20 |
| 负责人（Opus） | Opus（AI，Claude Code） |
| 档位 | L |
| 类型 | 重构（摘除）+ 新增（限流/超时） |
| 状态 | 实现中 |
| 关联需求 | OpenSpec 变更 `remove-gateway-view-agent-rate-limit`（proposal/specs/design/tasks 四件套） |
| 关联任务 | 无跨仓库对端 |
| 基线 commit | 3ab980aa2d2e2335c2f6294f3921ae2862c4ae32 |

## 目标与边界

**要解决什么：** 摘除无业务价值的前端"网关查看"页及其僵尸后端接口；为 `/api/agent/**` 增加网关全局限流（超限 429）；为前端统一请求出口增加超时中断与友好提示。

**不做什么（明确排除）：**
- 不做分布式/多实例限流（当前网关单实例），不做按 IP/用户维度限流
- 不清理 `rdmp/store.ts` 的死函数 `pingRdmp`（OpenSpec design.md 已记为延期问题）
- 不改 RDMP 路由行为、G03 探活调度与 `GET /api/v1/gateway/health` 聚合接口
- 不新增任何运行时依赖（无 Redis / Bucket4j）
- 不改依赖清单与构建配置（package.json / pom.xml 均不动）

## 验收口径摘要

见 `acceptance.feature` S1–S9（对应 OpenSpec 两份 delta spec 的全部 Scenario）。

## 验收场景评审

| 时间 | 评审人 | 评审结论 | 场景编号 |
|---|---|---|---|
| 2026-12-20 | Opus（兼 Terra 职责，单人项目角色合并） | 通过 | S1, S2, S3, S4, S5, S6, S7, S8, S9 |

## allowed_paths（Sol 只改这些）

```
.ai-collab/tasks/TASK-20261220-gateway-cleanup-ratelimit/**/*
openspec/changes/remove-gateway-view-agent-rate-limit/**/*
echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/config/GatewayProps.java
echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/filter/RateLimitFilter.java
echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/web/GatewayRoutesController.java
echannel-agent-gateway/src/main/java/com/nxch/agent/gateway/web/GatewayHealthController.java
echannel-agent-gateway/src/main/resources/application.yml
echannel-agent-gateway/src/test/java/com/nxch/agent/gateway/ratelimit/TokenBucketTest.java
echannel-agent-gateway/src/test/java/com/nxch/agent/gateway/ratelimit/RateLimitFilterTest.java
echannel-agent-web/src/App.vue
echannel-agent-web/src/api/gateway.ts
echannel-agent-web/src/api/http.ts
echannel-agent-web/src/api/client.ts
echannel-agent-web/src/gateway/config.ts
echannel-agent-web/src/gateway/health.ts
echannel-agent-web/src/views/GatewayView.vue
```

> 说明：`GatewayRoutesController.java`、`gateway/health.ts`、`GatewayView.vue` 为删除目标，仍列入白名单以便 git 记录删除动作；`RateLimitFilter.java` 与 `src/test/**` 为本任务新建文件。`openspec/` 目录为基线后新建（用户 2026-12-20 启用 OpenSpec 工作流），同列。

## 分工与授标

| 角色 | 交付输入 | 回收产物 | 状态 |
|---|---|---|---|
| Sol | 本任务卡 + api-contract.md | commit + 构建/自检摘要 | 进行中 |
| Terra | acceptance.feature | test-report.md | 进行中 |
| ~~Luna~~ | ~~走查路径 + 取证规范~~ | ~~screenshots/~~ | 未启用（roles.luna=false，前端走查由 Terra 以浏览器/响应证据承担） |

## 决策日志（WARN / 打回 / 例外都记这里）

| 时间 | 决策 | 依据 | 决策人 |
|---|---|---|---|
| 2026-12-20 | path-whitelist.json 的 allow 列表增补 `openspec/**/*` | 用户 2026-12-20 起启用 OpenSpec 工作流（openspec init + 探索/提案/实施全流程均用户主动发起），变更产物需入版本库；不增补则 check_paths 对 openspec/** 判 FAIL | Opus |
| 2026-12-20 | 限流实现选自写 Servlet Filter + 单机令牌桶（零依赖），否决 SCG RequestRateLimiter / Bucket4j | design.md D1：webmvc 变体兼容性未验证、单实例场景引 Redis 无收益 | Opus |
| 2026-12-20 | 档位定 L 而非默认 M | CLAUDE.md 档位表：跨模块（web + gateway）+ 新功能 | Opus |
| 2026-12-20 | 429 错误码定 4290 | design.md D3：rdmp 业务码占 1001–1010，独立分段避免冲突 | Opus |
| 2026-12-22 | client.ts 请求收敛到 http.ts 统一出口 | 原 client.ts 自带 fetch 抛普通 Error，与 design D4「统一出口 + 共用错误通道」不符；收敛后 timeoutMs 可覆盖、429/超时共用 ApiError、ChatPanel 零改动 | Sol |
| 2026-12-22 | WARN：全项目 `mvn -DskipTests package` 失败于 app 测试代码编译 | 失败点 `ProjectToolsTest.java:55`/`RequirementDialogueRuntimeTest.java:61`，属另一在途变更 `chat-rdmp-tool-calling` 的半成品，与本变更无关；gateway 模块独立 package/test 均通过，已记入 test-report.md | Sol |
| 2026-12-22 | WARN：app local profile 偶发 HttpMessageNotReadableException | 旧 jar 与源码不同步（工作区混入他变更），重试后 agent chat 正常返回 200，非本变更引入 | Sol |
| 2026-12-22 | WARN：路径门禁 FAIL 于根目录 `spec.md` | `spec.md` 为 2026-12-22 spec-pm 生成的产品需求规格草案，非本变更产物、不在 path-whitelist allow 列表；dashboard 显示 19 个任务路径门禁全部 FAIL，属工作区既有状态。**已按用户 2026-12-22 决策将 `spec.md` 加入 path-whitelist allow 列表**，门禁 FAIL 清零 | Sol |
| 2026-12-22 | 移除 .gitignore 的 `/openspec` 忽略规则 | 白名单 allow 已含 `openspec/**/*` 且既有决策要求"变更产物需入版本库"，但 .gitignore 忽略整个 `/openspec` 导致新主规格无法入库（白名单与 ignore 规则矛盾）。按用户 2026-12-22 决策移除该行，使 openspec 产物正常入库。注：`.gitignore` 的 `/docs` 与白名单 `docs/**/*` 仍存在同类矛盾，本次未处理 | Sol |

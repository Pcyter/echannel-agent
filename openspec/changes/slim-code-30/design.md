# Design

## Context

见 `proposal.md` 的 Why。这里只记设计所需的事实与约束。

**基线（有效代码行，剔除空行与注释；口径：`src/main` 与 `src` 下 `.java`/`.vue`/`.ts`，不含 `src/test`、`node_modules`、`target`、`dist`）**

| 模块 | 主代码 | 测试代码 |
| --- | --- | --- |
| `echannel-agent-app` | 2,941 | 1,565 |
| `echannel-agent-rdmp` | 1,311 | 253 |
| `echannel-agent-core` | 955 | 247 |
| `echannel-agent-model` | 730 | 382 |
| `echannel-agent-gateway` | 378 | 132 |
| `echannel-agent-config` | 112 | 112 |
| `echannel-agent-tools` | 140 | 0 |
| `echannel-agent-web`（前端） | 2,951 | 0 |
| **合计** | **9,518** | **2,691** |

> 口径落地时（`scripts/sloc-report.ps1`）实测主代码 9,518，较规划期临时统计的 9,501 多 17 行：规划期对 `.vue` 内联块注释的处理有偏差。**以脚本输出为唯一基线**，后续所有批次的降幅都按 9,518 计算。

**关键约束**

- app 与 rdmp 的异常处理**不是同一套口径**：app 用 HTTP 语义码（400/403/404/503/500）与面向使用者的中文文案；rdmp 用业务码（1001/1006/500）与简短文案。二者只能共享骨架，不能共享映射。
- app 的 `core.guard.TraceContext` 只存 ThreadLocal；rdmp 的 `rdmp.trace.TraceContext` 额外写 MDC（`logback-common.xml` 依赖 `%X{traceId}`）。共享实现必须保留 MDC 写入。
- rdmp 的 pom 依赖 `echannel-agent-config`，不依赖 core；app 依赖 config + core。因此共享 Web 基础设施只能落在 **config**，落在 core 会让 rdmp 反向依赖 core。
- `newland` 与 `agnes` 的差异只有：鉴权头（Bearer vs `x-api-key`）、URI 前缀（`/v1/messages` vs `/messages`）、读超时与截断重试（仅 newland 有）。其余请求体构造、`content` 块解析、`usage` 解析逐行相同。
- 前端没有单元测试，只有 `vue-tsc --noEmit` 与 `vite build`；`scripts/e2e-smoke.ps1` 覆盖的是后端接口，不覆盖界面交互。

## Goals / Non-Goals

**Goals**

- 有效主代码 9,518 → **目标 ≤6,650**（约 -30%），保守可达约 6,900（-27%），度量可复现。
- 冗余收敛成"一处实现"：Web 信封 / trace / 异常骨架、Anthropic Messages 协议、前端 HTTP 出口。
- 每批改动都可独立验证、独立回滚，全程 `mvn test` 全绿。

**Non-Goals**

- 不改部署拓扑、不改接口契约、不改数据模型、不删能力。
- 不为了压行数合并无关职责（禁止把 service 塞进 controller、把 DTO 塞进实体来"省文件"）。
- 不清理 `docs/`、`.ai-collab/`、`spec.md` 等文档产物——它们不属于有效代码口径。
- 不动 core 的端口抽象（`AgentRuntime`、`ModelGateway`、`AgentTool` 等）；端口是扩展点，压缩它会伤架构。
- 不引入前端测试框架（Playwright/Vitest）：本次是精简，新增测试栈会带来新代码与依赖；前端基线由类型检查、构建与手工清单承担，后续如需另开变更。

## Decisions

### D1 共享 Web 基础设施放在 `echannel-agent-config`

新建 `com.nxch.agent.config.web`：`ApiResponse`（record）、`TraceContext`（ThreadLocal + MDC）、`TraceIdFilter`、`ApiExceptionSupport`（校验失败/兜底/404 的可复用处理骨架）。

app 与 rdmp 各自的 `GlobalExceptionHandler` 保留为薄壳（各约 20 行），继续声明自己的 `@ExceptionHandler` 方法与码值；骨架类只提供字段标签拼装、兜底日志与 404 文案模板。

- 备选：新建 `echannel-agent-shared` 模块 —— 为 4 个类新增一个 Maven 模块，构建与依赖图都变复杂，否决。
- 备选：放进 core —— rdmp 不依赖 core，会把依赖方向搞成 rdmp→core，破坏现有分层，否决。

预计：配置模块 +38 行，app/rdmp 合计 -200 行左右（净减）。

### D2 `AgentProperties` 改 record

`@ConfigurationProperties(prefix = "agent")` 改为嵌套 record + 构造绑定（`@ConfigurationPropertiesScan` 已具备），默认值写在 record 紧凑构造器或 `@DefaultValue`。配置键 `agent.*` 全部保持不变，`application*.yml` 一行不改。

`Dialogue.effectiveTimeoutSeconds()` 这类有逻辑的收敛方法保留，放到 record 里做实例方法。

- 备选：引入 Lombok —— 新增编译期依赖、IDE 配置成本，且团队当前零 Lombok，否决。
- 备选：保留类只删注释 —— 不解决 283 行样板，否决。

预计：283 → 90 行。

### D3 Anthropic Messages 抽公共实现（模板方法）

新增 `AnthropicMessagesGateway`（抽象类）：负责建 `RestClient`（可配超时）、拼 `system`/`messages`、发 POST、解析 `content` 文本块与 `usage`、抛 `ModelInvocationException`。子类只实现三个钩子：`endpoint()`、`applyAuth(headers)`、`provider()`；截断重试逻辑留在 `NewlandRawModelGateway`（它独有的 `stop_reason` 处理与预算控制）。

- 备选：让 agnes 复用 newland 的完整实现 —— agnes 没有截断重试语义，合并会引入行为差异，否决。
- 备选：抽成组合对象（`AnthropicClient` 委托）—— 也行，但会多一层对象与转发方法；抽象类更省行数，且两者本就是同一协议的两种部署。

预计：336 → 150 行。

### D4 前端单一 HTTP 出口

`api/http.ts` 增加 `unwrap?: boolean`（默认 true）：`unwrap: false` 时返回解析后的原始 JSON、不做 `{code,data}` 解包、不抛业务 `ApiError`，供 `api/gateway.ts` 读取网关裸响应（`targets` 挂顶层）使用。`api/client.ts` 的 `RequestOptions` 直接复用 `HttpOptions`。

视图侧抽 3 个组合式函数与 2 个共享组件：

- `usePagedQuery`（分页 + 筛选 + 加载/错误状态）—— `RequirementsView`、`DictsView` 共用
- `useOptimisticForm`（version + 提交 + 冲突提示）—— `RequirementDrawer`、`DictsView` 共用
- `useDictOptions`（字典项加载与缓存）—— 三个视图共用
- `<DataTablePanel>`、`<FormDrawer>` —— 统一表格外壳与抽屉表单

- 备选：引入 Pinia 统一状态 —— 依赖增加，且当前规模不需要，否决。
- 备选：整站重写 —— 与"等价重构"冲突，否决。

预计：2,934 → 1,850 行。

### D5 两个 Redis Store 抽共用操作

`RedisConversationHistoryStore` 与 `RedisSessionStore` 共用 `StringRedisTemplate` + Jackson 序列化的模式：抽出 `RedisJsonOps`（读/写/删/扫描，含 key 前缀与 TTL 参数）。**key 结构、TTL 语义、序列化格式全部保持不变**，由测试断言 key 形态与过期行为。

预计：439 → 320 行。

### D6 分批 + 每批留痕

按模块分 4 批，每批一个 commit、一次度量、一次全量闸门：

```
B1 共享 Web 基建 + 配置 record 化     app/rdmp/config
B2 模型协议合并 + app 对话与 Redis 收敛  model/app
B3 rdmp 服务层收敛                    rdmp
B4 前端请求层与视图原语                web
```

任一批闸门失败即回滚该批，不带病进入下一批。每批结束把 `scripts/sloc-report.ps1` 输出贴进 `tasks.md` 对应条目。

### 模块配额（估算值，±10%）

| 模块 | 基线 | 目标 | 变化 |
| --- | --- | --- | --- |
| app | 2,941 | 1,985 | -32% |
| rdmp | 1,311 | 950 | -28% |
| core | 955 | 850 | -11% |
| model | 730 | 525 | -28% |
| gateway | 378 | 300 | -21% |
| config | 112 | 150 | +34%（接收共享基建） |
| tools | 140 | 140 | 0 |
| 前端 | 2,951 | 2,005 | -32% |
| **合计** | **9,518** | **6,900** | **-27%** |

**关于 -30% 的诚实说明**：上表是逐文件估算后的保守值，合计 6,900（-27%）。要摸到 6,650（-30%）还差约 250 行，只能来自 B5 的二次清理——零散值对象与实现合并、重复 DTO 消解、前端类型定义合并、未使用配置项与分支移除。

盘点时我逐个查过 core 里的可疑类（`Confidence`、`RiskLevel`、`Evidence`、`Clarification`、`Action`、`TurnStatus`、`AgentReply` 等），**没有发现真正的死代码**：引用数都在 16 以上，`MockRawModelGateway` 也只是靠 `@ConditionalOnProperty` 装配而非编译期引用。所以不存在"删掉一批没人用的类就达标"的捷径。

配额是分配目标不是承诺：某模块压不动时，缺口由其他模块补，**不允许通过删功能、删测试、合并无关职责来凑数字**。最终未达 -30% 就在 tasks 收口条目里写实测值与差距原因。

## Risks / Trade-offs

- **"等价"做丢**（最高风险）→ 先补契约测试再动刀；共享骨架只搬结构不搬文案；每批跑 `scripts/e2e-smoke.ps1` 全段 + 模块测试。
- **record 化配置与构造绑定冲突**（`@ConfigurationProperties` + record 需要单一构造器、默认值处理）→ 先在 config 模块做一次最小验证（一个嵌套 record），通过后推广；失败则退回"类 + 精简 getter"。
- **共享 trace 丢 MDC，rdmp 日志 traceId 变 "-"** → 共享 `TraceContext` 统一写 MDC；加一条断言：请求后 MDC 含 traceId。
- **Redis 合并改变 key/TTL** → 合并前先写 key 形态断言（前缀、过期秒数），合并后必须仍绿。
- **前端压缩伤可读性** → 护栏：SFC ≤200 行、单函数 ≤40 行；抽出的是重复原语，不是把三张表硬合成一张"万能表"。
- **前端行为无自动化兜底** → 每批后按手工清单过 6 条主路径（对话、会话切换/改名/删除、需求列表筛选、需求详情编辑与流转、字典增删改、审批面板）；后续可评估引入 Playwright（见 Open Questions）。
- **-30% 达不到** → 如实报告实测与差距，由用户决定是否追加（例如合并部署单元），不擅自扩大范围。

## Migration Plan

无数据迁移、无部署变更。落地顺序即 B1→B4，每批独立提交：

- 若某批引入回归且 30 分钟内无法定位：`git revert <该批 commit>`，回到上一批绿状态，把问题记录到 tasks 再重做。
- 全部完成后跑一次三进程 + 冒烟 + 前端构建，作为收口证据。

## Open Questions

- **已结论（第 6 批后机器核对）**：前端 `types.ts` 与 `api/rdmp.ts` 不存在重复声明——自动比对 `src` 下全部 `interface/type` 名后，7 个同名项逐行核对均为视图 import 里的 `type X`，故**无需拆分 `types/` 目录**，该问题关闭。
- 前端手工清单是否需要固化成独立验收文档：`/docs` 被 `.gitignore` 忽略，现落在 `openspec/changes/slim-code-30/manual-checklist.md`，收口时按需决定是否迁出。
- **目标值更正**：实测七批后为 9,185（-3.5%），且样板普查与重复块普查均显示"能整块删的样板已基本清零、结构性冗余上限约 200 行"（详见 `progress.md`「残余样板普查」「第 7 批」）。等价重构口径下 **6,650（-30%）确认不可达**，终态即 **9,185（-333 行，-3.5%）**；若需继续逼近，只能放宽口径（合并对外视图 DTO、废弃遗留兼容格式、删减能力），需用户决定。

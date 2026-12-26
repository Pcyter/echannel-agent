# Proposal: 建立 echannel-agent 开发规约（dev-standards）

## Why

本仓库的工程约束分散在三处且都不完整：`.claude/CLAUDE.md` 管协作流程与路径红线，但"模块地图"和"高风险清单"至今是"（待补充）"占位；`docs/ARCHITECTURE.md` §7 自己在 P2 里记着"无 CODING_STANDARDS.md / CONTRIBUTING.md / ADR"这一治理缺口；`.ai-collab` 门禁只管契约完整性与路径白名单。于是 218 个 Java 类、9 个模块没有统一的写法底线，代码评审只能靠个人经验，AI 生成代码也没有可引用的判定依据。

同集团的 `echannel-cloud` 已有一份成熟的 `dev-standards` skill，但它建立在本项目并不存在的技术前提上：Lombok（`@Data`/`@Builder`/`@EqualsAndHashCode`）、`serialVersionUID`、Feign 契约、MyBatis 级联与 Fastjson 禁令。本仓库实测 `import lombok` **0 处**、DTO 统一用 Java `record`（如 `controller/ApiResponse`）、ORM 仅 `echannel-agent-rdmp` 用 MyBatis-Flex 1.11.8、服务间协作走 A2A/AG-UI 而非 Feign。照搬会造出一批与代码事实冲突的"假规则"。

而本项目真正高频出事故的地方也不在通用 Java 写法，而在 AI 工程红线：绕过 `GuardedModelGateway` 直连模型、工具白名单"默认拒绝"仅在注册层生效、MCP 写工具双侧授权、`traceId` 断链、日志把提示词或请求正文打出去。这些规则目前只存在于架构文档的散文里，没有可引用的条款编号。

## What Changes

- **新增 `.claude/skills/dev-standards/SKILL.md`（v1.0.0）作为唯一源**，两段式结构：`A` 系列为《阿里巴巴 Java 开发手册》基线（剔除本项目不适用项），`P` 系列为本项目铁律；条款分【强制】【推荐】【参考】三档并逐条编号，评审时可直接引用"违反 P2-3"。
- **A 系列（编程基线）**：命名、常量与魔法值、POJO（record 优先、禁 Lombok 混入、包装类型与 `null` 语义）、集合与字符串、并发（虚拟线程下的 `ThreadLocal` 清理、禁用 `Executors` 工厂方法）、异常与 NPE 防御、日志写法（占位符、传异常对象、禁打印正文）。
- **P 系列（项目铁律）**：
  - `P1` 模块与依赖方向（`app → runtime → {model, tools} → core`、`graph → core`、`rdmp` 独立、`core` 零业务；`config` 只放公共配置与 logback）。
  - `P2` 模型与守门：唯一出网口 `GuardedModelGateway`，禁止注入 raw 通道；分级命中即拒不做部分放行；脱敏与 AUDIT 不得旁路。
  - `P3` 工具与身份：工具名 snake_case、重复注册即失败；MCP 写工具必须带 `X-User-Id`/`X-Trace-Id` 与 `X-Allowed-Tools` 显式授权，双侧默认拒绝；不得信任客户端自报身份。
  - `P4` 链路与响应：`X-Trace-Id` 全链透传、`TraceContext` 在 `finally` 清理；统一信封 `{code, message, data, traceId}`，`0` 成功、`1001–1012` 业务码，禁止各服务自造 code 语义。
  - `P5` 数据层（rdmp）：MyBatis-Flex 用法、乐观锁 `@Column(version = true)`、逻辑删除、`#{}` 占位、`count(*)`、`in` 元素上限、事务边界。
  - `P6` 配置与密钥：环境变量注入、生产无默认值、禁硬编码地址与口令、禁提交 `.env.local`。
  - `P7` 前端与验收：Vue 3 + TS + Vite 分层（`api/` 收口 HTTP、组件不拼 URL）、`vue-tsc` 类型检查、`mvn test` 与 `scripts/e2e-smoke` 的通过口径，以及 OpenSpec 归档前先同步主规格的流程约束。
- **入口与去重**：`.claude/CLAUDE.md` 增一行规约入口；`docs/ARCHITECTURE.md` §7 的"无 CODING_STANDARDS.md"改为指向该 skill，不另建第二份正文，避免双份文档漂移。
- **`.gitignore` 最小放行 `.claude/skills/dev-standards/**`**：现规则为 `.claude/*` 仅放行 `!.claude/CLAUDE.md`，不放行则该规约进不了仓库、团队与后续 agent 都拿不到。
- **明确不做**：不新增依赖、不改任何运行期行为、不引入 p3c/Checkstyle 自动扫描（仓库当前无 CI 与插件配置）。

## Capabilities

### New Capabilities

- `dev-standards`: 开发约束本身的可执行契约——条款可判定且有编号、项目特有条款须锚定可核对的代码事实、评审按编号引用并区分阻断与建议、条款与实现冲突时以代码为准并登记修订、唯一源与入口可达、版本变更留痕。

### Modified Capabilities

- 无。本次不改动任何既有能力的行为要求（`ops-observability` 的日志**打点范围**由在飞变更 `add-comments-and-logging` 定义，本规约只定义日志**写法底线**）。

## Impact

- **代码**：无运行期代码改动。新增 `.claude/skills/dev-standards/SKILL.md`；修改 `.claude/CLAUDE.md`（+1 行入口）、`docs/ARCHITECTURE.md`（§7 一段措辞）、`.gitignore`（+1 条放行规则）。
- **接口与依赖**：无新增端点、无依赖变更。
- **流程**：后续 code review、AI 生成代码自查、OpenSpec 变更的 `tasks.md` 写作，统一以条款编号为引用单位；`.ai-collab` 门禁管"流程与路径"，本规约管"代码写法"，两者不互相替代。
- **与在飞变更的关系**：`add-comments-and-logging` 决定日志打在哪些节点，本规约只决定日志怎么写；`slim-code-30` 的有效代码口径不受影响（本次为纯文档变更，不产生有效代码行）。

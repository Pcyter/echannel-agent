# Design

## Context

动机见 `proposal.md - Why`，行为契约见 `specs/dev-standards/spec.md`。本设计只解决"规约怎么落、写到哪、和现有治理件怎么分工"，并锁定几个会决定成败的现状约束（均为实测）：

| 事实 | 值 | 对规约的约束 |
| --- | --- | --- |
| 语言与框架 | Java 21、Spring Boot 4.2.1、Cloud 2026.0.1、Spring AI 2.1.1、AgentScope 2.0.5 | 条款只能引用这些版本已有的能力 |
| 规模 | 9 个 Maven 模块、218 个 Java 文件（不含 `target/`） | 规约必须短，否则不会被读完 |
| Lombok | `import lombok` 实测 0 处；DTO 用 `record` | 阿里手册与友邻规约里所有 Lombok 条款一律不适用 |
| ORM | 仅 `echannel-agent-rdmp` 用 MyBatis-Flex 1.11.8 + MySQL | 数据层条款限定在该模块，不能全局强制 |
| 接口信封 | `app`/`graph`/`rdmp` 各有一份 `controller/ApiResponse` record：`{code, message, data, traceId}`，`0` 成功、业务码 1001–1012 | 条款管"字段与码值范围"，不管"该不该合并成公共类" |
| 协作 | 服务间为 A2A 1.0 JSON-RPC / AG-UI，无 Feign、无 MQ、无 Seata | 友邻规约的 Feign/MQ/TCC 章节整体删除 |
| 配置 | 公共配置与 `logback-common.xml` 在 `echannel-agent-config`；三服务 `<include>` 复用 | 日志条款引 `config` 模块，不各服务自建 |
| 版本控制 | `.gitignore` 为 `.claude/*` + `!.claude/CLAUDE.md`；`/docs` 亦被忽略（存量文件靠早先跟踪留存） | 规约放 `docs/` 会被忽略，放 `.claude/skills/` 必须显式放行 |
| 无自动扫描 | 仓库无 CI、无 p3c/Checkstyle 配置 | 【强制】项只能靠评审与自检清单兜底，不能写"CI 会拦" |

## Goals / Non-Goals

**Goals**

- 一份文件同时服务两类读者：人（评审依据）与 AI（生成代码前的自查清单）。
- 条款可判定、可引用、可追溯出处；与代码冲突时能定位到具体条款号去修文档。
- 把最容易出事故的 8 条红线放在文首，读完第一屏就能用。

**Non-Goals**

- 不写教程、不复述框架文档；不解释"什么是幂等"这类通用概念。
- 不引入构建期检查（Checkstyle/p3c/ArchUnit），不在本次改 pom 或 CI。
- 不合并三份 `ApiResponse`、不重构任何类——那是独立变更的事。
- 不定义任何能力的业务行为（日志打点范围、错误码语义、接口字段都归各自规格）。

## Decisions

### D1 唯一源放 `.claude/skills/dev-standards/SKILL.md`，不建 `docs/CODING_STANDARDS.md`

三个候选：`.claude/skills/`、`docs/`、仓库根。选 `.claude/skills/`：①AI 工具按目录发现 skill，天然带 frontmatter（name/description/触发词），比裸 md 更易被调用；②与友邻项目 `echannel-cloud` 的落位一致，迁移成本最低；③`docs/` 在 `.gitignore` 里被整目录忽略，放那里要 `git add -f`，下次谁新增文件都会踩坑。

配套改 `.gitignore`，只放行这一个目录：

```gitignore
.claude/*
!.claude/CLAUDE.md
!.claude/skills/dev-standards/**
```

放行粒度到目录而非 `.claude/skills/*`，避免把将来本地实验性 skill 一并入库。

### D2 条款分 `A`/`P` 两段，而不是一张扁平清单

`A` 段承接《阿里巴巴 Java 开发手册》的通用基线（命名、常量、POJO、集合、并发、异常日志、NPE），`P` 段是本项目独有的铁律。理由：评审引用 `A6-3` 与 `P2-1` 时，读者一眼知道前者是"Java 常识"、后者是"这个项目才会犯的错"；迁移时也能整段替换而不动另一段。

编号规则：`A<章>-<序>`（`A1-4`）、`P<域>-<序>`（`P4-2`）。每条款一行，形如：

```
- 【强制】P2-1 模型调用只经 GuardedModelGateway；禁止把 RawModelGateway 注入业务类。
  出处：GuardedModelGateway 为 @Primary，ModelGatewayConfig 装配；raw 通道不进业务。
```

### D3 友邻规约按"技术栈体检"迁移，保留 / 改写 / 删除三选一

不整体复制 `echannel-cloud` 的 v2.0，逐节判定：

| 处理 | 条款 |
| --- | --- |
| **保留**（通用且无栈依赖） | 命名风格、禁魔法值、`BigDecimal(String)`、整型包装类 `equals`、集合遍历与 `subList`、`StringBuilder`、`try-with-resources`、日志占位符与传异常对象、NPE 防御、`switch` default、卫语句 |
| **改写**（同类问题、本项目形态不同） | `R<T>`/`PageResult` → `ApiResponse` record 与 1001–1012 码值；MyBatis-Flex 的具体用法（`@Column(version = true)` 乐观锁、逻辑删除、`TableDef`）；缓存条款 → 会话/历史 Redis key 与 TTL；MQ 幂等 → 写工具与 A2A 重试的幂等；`@Slf4j` → 显式 `LoggerFactory`（零 Lombok） |
| **删除**（本项目无对应物） | Lombok `@Data`/`@Builder`/`@EqualsAndHashCode(callSuper)`、`serialVersionUID`、Feign 版本与超时、`@Encrypt` 信封加密、Nacos 配置优先级、XXL-JOB 分布式调度、Seata TCC/Saga、500 万分库分表、Fastjson/Gson 禁令（改为"统一 Jackson 2.21.8，不新增 JSON 库"） |
| **新增**（本项目独有） | `P1` 模块依赖方向与 `core` 零业务；`P2` 守门唯一出口；`P3` 工具注册与 MCP 写授权；`P4` `traceId` 全链与信封；`P7` 前端分层与验收口径 |

删除项不是"漏了"，规约末尾设"与 echannel-cloud 规约的差异"小节逐条说明原因，避免后人误以为缺失又补回来。

### D4 只有【强制】进阻断，执行靠评审与自检，不假装有 CI

仓库无 CI、无 p3c 插件。若把【强制】写成"流水线会拦"，规则当场失信。因此：档位定义写明"【强制】＝评审阻断项"；【强制】控制在 45–55 条（再多评审无法逐条过）；另在文首给"红线速查 8 条"（守门旁路、raw 通道注入、客户端自报身份、printStackTrace、吞异常、日志打正文、`${}` 拼 SQL、直接改生产配置），这 8 条是任何人看一眼就能查的。

### D5 与 `add-comments-and-logging` 分工：它定"打哪里"，本规约定"怎么写"

在飞变更 `add-comments-and-logging` 已列出各层打点清单（rdmp 五动作、gateway 限流聚合、app 模型与工具、model 通道诊断）。本规约不重复清单，只写写法底线（占位符、传异常对象、不打印提示词与正文、级别口径、脱敏边界）并指向 `ops-observability` 规格。两条线并行不冲突：即便日志变更未落地，写法条款照样成立。

### D6 与 `.ai-collab` 门禁分工：门禁管流程，规约管代码

`.ai-collab/gates/run_all.py` 已有四类检查（contract / paths / ready / trace），管的是"有没有契约、动没动白名单外的文件、验收是否先写、是否留了 trace"。规约不重复这些，也不复制 `path-whitelist.json`；只在 `P7` 写一句"门禁 FAIL 不得宣称完成；规约违规不得用门禁通过来抵"。

### D7 篇幅与结构：≤220 行，项目条款必带出处

超过 220 行 AI 与人都会跳读。控制手段：每条款一行；出处写成一句短注（类名/路径/实测值），不展开解释；把"常见错误示例"压到每条最多 1 行反例，不写大段代码。若条款继续增长，拆 `appendix.md` 放"条款—出处对照表"，正文只留判定条件。

### D8 演进机制：版本 + 变更日志 + "同坑两次即固化"

沿用小庞姐规则里"同一错误纠正两次后生成固定检查清单"的思路，也沿用 `CLAUDE.md` 已有的"新的坑被纠正两次，就补一条"。落地为：头部版本表（版本/生效日期/维护人/变更日志），每次改条款必升版本；条款新增必须写触发场景（哪次评审、哪个 bug），否则视为无效条款。

## Risks / Trade-offs

| 风险 | 影响 | 缓解 |
| --- | --- | --- |
| `.gitignore` 放行过宽，把本地实验 skill 也入库 | 仓库噪音、误提交 | 只放行 `.claude/skills/dev-standards/**`；落地后跑 `git check-ignore -v` 与 `git status` 双向核对 |
| 条款与代码漂移（改了端口/模块/信封却没改规约） | 规约变成"假规则"，比没有更糟 | `ARCHITECTURE.md` §8 已有"改动涉及模块依赖、安全链路、接口面、配置默认值时必须同步本文"的约定，规约挂到同一条上；任务卡加核对项 |
| 规约过长被跳过 | 形同不存在 | 限 220 行 + 文首 8 条红线 + 每条款一行 |
| 与友邻规约差异被误读为遗漏 | 后人把不适用条款补回来 | 设"差异说明"小节，逐条写"为什么删" |
| 无自动扫描导致【强制】项漏检 | 违规靠人眼 | 【强制】限 50 条内；评审模板固定三段输出；`P` 系列每条对应一个可 grep 的特征（如 `Executors.new`、`printStackTrace`、`${`） |

## Migration / Rollout

1. 建文件与骨架 → 写 `A` 段 → 写 `P` 段 → 写差异说明 → 改 `.gitignore` 放行 → 挂入口（`CLAUDE.md`、`ARCHITECTURE.md` §7）。
2. 自检：`git check-ignore` 无输出；条款抽查 10 条能指到真实文件/配置；全文 ≤220 行。
3. 演练：拿一个真实类（如 `RequirementService`）按规约跑一次 CR，验证"阻断项/建议项/项目约定项"三段能产出具体条目，且引用编号成立。
4. 回滚：纯文档变更，`git revert` 单个 commit 即可，无数据与运行期影响。

## Open Questions

- 是否需要在 `.ai-collab/tasks/*/task.md` 模板里加一行"适用条款号"（默认不加，避免任务卡膨胀；等第一次实际评审觉得有用再补）。
- `graph` 模块的 `ApiResponse` 若将来与 `app`/`rdmp` 合并，`P4` 条款需同步——本变更不预判，按"合并时再改条款"处理。

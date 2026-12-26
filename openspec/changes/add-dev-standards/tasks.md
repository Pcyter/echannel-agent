# Tasks

## 1. 骨架与文首红线

- [x] 1.1 建 `.claude/skills/dev-standards/SKILL.md`：frontmatter 写 `name: dev-standards`、`description`（含触发词：开发规约、代码评审、阿里规约、code review、CR、AI 红线）、适用模块清单；正文先落头部版本表（v1.0.0 / 生效日期 / 维护人 / 变更日志）；验证：文件被 AI 工具识别为 skill，头部四项齐全
- [x] 1.2 写"术语表"（`ApiResponse`、`P` 系列、`GuardedModelGateway`、raw 通道、MCP 写工具、A2A/AG-UI、`traceId`、`TableDef`），每条一句话；验证：正文后续出现的缩写均能在表内查到，无未定义术语
- [x] 1.3 写"档位定义"（【强制】＝评审阻断项、【推荐】＝偏离需在 PR/任务卡写理由、【参考】＝鼓励）与"红线速查 8 条"（守门旁路、raw 通道注入、客户端自报身份、`printStackTrace`、吞异常、日志打正文/提示词、`${}` 拼 SQL、直接改生产配置）；验证：首屏读完后，8 条每条都能在后续正文找到对应编号条款

## 2. A 段：阿里基线（只留适用项）

- [x] 2.1 `A1` 命名与常量：类/方法/常量/包名规则、禁无意义缩写、禁魔法值、枚举命名；验证：条款中零处涉及 Lombok
- [x] 2.2 `A2` POJO 与取值：`record` 优先、POJO 用包装类型与 `null` 语义、`BigDecimal(String)`、整型包装类 `equals`、`Objects.equals`、`Map` key 重写 `hashCode/equals`；验证：每条给出可 grep 的违规特征（如 `new BigDecimal(0.1`、`==` 比较 `Long`）
- [x] 2.3 `A3` 集合与字符串：`subList` 视图、`Arrays.asList` 定长、遍历中修改用 `removeIf`、`entrySet`、循环内 `StringBuilder`、常量前置 `equals`；验证：条款与 `echannel-agent-core`、`rdmp` 现有写法不冲突（抽查 3 个类无矛盾）
- [x] 2.4 `A4` 并发：禁 `Executors` 工厂方法、`DateTimeFormatter` 替代 `SimpleDateFormat`、`ThreadLocal` 必须 `finally` 清理（引 `TraceIdFilter`/`TraceContext` 为范例）、禁止锁包装类型、虚拟线程下不得依赖线程绑定缓存；验证：`A4` 每条都在现有代码里能找到正例或反例出处
- [x] 2.5 `A5` 控制语句：`switch` 必 `default`、超 3 层嵌套改卫语句/策略、避免取反逻辑；验证：条款可判定（"超过 3 层 if-else"给出计数口径）
- [x] 2.6 `A6` 异常与日志：禁吞异常、禁异常控流程、`try-with-resources`、日志占位符、`log.error` 必传异常对象、禁 `System.out`/`printStackTrace`、级别口径、业务异常统一 `BizException` + 全局处理器；验证：与在飞变更 `add-comments-and-logging` 的写法口径一致（对比其 `design.md` D2/D5，无相互矛盾句）

## 3. P1–P2：模块边界与模型守门

- [x] 3.1 `P1` 依赖方向：`app → runtime → {model, tools} → core`、`graph → core`、`rdmp` 独立、`core` 零业务依赖、`config` 只放公共配置与 `logback-common.xml`、`runtime` 启动类被 `app` 排除；验证：条款逐句对照 `docs/ARCHITECTURE.md` §9.1 表格与各模块 `pom.xml`，无一句与实现不符
- [x] 3.2 `P2` 模型与守门：唯一出网口 `GuardedModelGateway`（`@Primary`）、禁注入 raw 通道、分级命中即拒不做部分放行、脱敏不得关闭、AUDIT 只记哈希与元数据、通道必须设超时；验证：每条附出处（类名），并给出违规 grep 特征（`RawModelGateway` 出现在 `app/runtime` 业务类）
- [x] 3.3 `P2` 补充"新增模型通道"的接入步骤（实现 `RawModelGateway` + `@ConditionalOnProperty` + 不可设为 `@Primary`）；验证：步骤可被后续开发者照做，不涉及改 `GuardedModelGateway` 判定逻辑

## 4. P3–P4：工具授权、链路与响应

- [x] 4.1 `P3` 工具与身份：工具名 snake_case、重复注册即失败、`ToolRegistry.require` 未注册抛异常、`require(name, allowedTools, permissions)` 白名单语义、MCP 写工具必带 `X-User-Id`/`X-Trace-Id`/`X-Allowed-Tools`、双侧默认拒绝、禁止信任客户端自报身份（引 `ARCHITECTURE.md` §4 已知问题 1 为反例）；验证：条款与 `McpToolAuthorization`、`NodeToolPermissions` 实现一致
- [x] 4.2 `P4` 链路与响应：`X-Trace-Id` 生成/透传/回写、`TraceContext` 清理、信封字段固定 `{code, message, data, traceId}`、`0` 成功与 `1001–1012` 码值范围、失败信息为可读中文且不含异常类名/SQL/内网地址、禁各服务自造 code 语义；验证：三份 `ApiResponse` 实测字段一致，条款写明"是否合并另议，不属本规约"
- [x] 4.3 `P4` 补流式与 A2A 写法约束：AG-UI 只推用户可见摘要、`RUN_FINISHED.outcome.interrupts[]` 结构不得改、A2A `protocolVersion="1.0"` 固定、超时配置必须小于网关层；验证：条款能从 `AguiEventMapper`、`A2aProtocol` 找到对应实现

## 5. P5–P6：数据层与配置密钥

- [x] 5.1 `P5` 数据层（限 `echannel-agent-rdmp`）：MyBatis-Flex 1.11.8 用法、`#{}` 占位禁 `${}` 拼用户输入、动态列走白名单、`count(*)`、`UPDATE/DELETE` 必带 `WHERE`、索引列禁函数、`in` ≤1000、乐观锁 `@Column(version = true)` 与冲突返回码、逻辑删除口径、事务只包必要范围且不得包模型调用；验证：条款对照 `RequirementService`、`ReqRequirement` 实体，乐观锁与 `TERMINAL_STATUSES` 等既有约定被正确引用
- [x] 5.2 `P6` 配置与密钥：密钥/口令走环境变量、生产无默认值、禁硬编码地址、禁提交 `.env.local`、公共配置进 `echannel-agent-config`、新增可调参数支持环境变量覆盖；验证：对照 `.gitignore`（`.env.local` 已忽略）与 `application*.yml` 实际结构，无冲突
- [x] 5.3 `P6` 明确"配置改动属于人工确认范围"（沿用 `CLAUDE.md` 红线：依赖清单、构建配置、`.env.*`、部署脚本需人工确认）；验证：该条与 `CLAUDE.md` 原文措辞不矛盾

## 6. P7：前端、测试与变更流程

- [x] 6.1 `P7` 前端：`echannel-agent-web` 的 `api/` 收口 HTTP（`http.ts`/`client.ts`/`agui.ts`/`rdmp.ts`/`graph.ts`）、组件不拼 URL、类型定义进 `types.ts`、`vue-tsc --noEmit` 必须通过、AG-UI 帧解析只在 `api/agui.ts`；验证：条款对照 `src/` 实际结构，抽查 `ChatPanel.vue` 无直接拼接口路径
- [x] 6.2 `P7` 测试与验收：单测 JUnit 5 + AIR/BCDE、禁 `System.out` 断言、核心工具类必须有测试、`mvn clean test` 全绿、`scripts/e2e-smoke.sh` 冒烟口径、门禁 `python .ai-collab/gates/run_all.py <task-id>` 全绿才可宣称完成；验证：命令与现有 `scripts/`、`.ai-collab/gates/` 文件名逐一对应
- [x] 6.3 `P7` 变更流程：OpenSpec `explore → propose → apply → archive → sync-specs`；归档前必须先同步主规格再移动目录（归档后主规格残留旧口径是最常见错误）；验证：条款与 `openspec/changes/archive/` 下既有目录的实际形态一致

## 7. 差异说明与入口挂接

- [x] 7.1 写"与 echannel-cloud 规约的差异"小节：保留 / 改写 / 删除三张清单，删除项逐条写原因（Lombok、`serialVersionUID`、Feign、MQ、Seata、Nacos、XXL-JOB、分库分表、Fastjson）；验证：读者能据此判断"为什么这里没有某条"
- [x] 7.2 改 `.gitignore`：在 `!.claude/CLAUDE.md` 后加 `!.claude/skills/dev-standards/**`；验证：`git check-ignore -v .claude/skills/dev-standards/SKILL.md` 无输出，`git status --short` 中该文件为 `??`（未被忽略）
- [x] 7.3 挂入口：`.claude/CLAUDE.md` 增一行"开发规约：`.claude/skills/dev-standards/SKILL.md`（评审与生成代码前必读）"；`docs/ARCHITECTURE.md` §7 P2 行"无 CODING_STANDARDS.md"改为"开发约束见 `.claude/skills/dev-standards/SKILL.md`"；验证：两处均只引用不复制正文，`grep -c "P2-1"` 在 `CLAUDE.md`/`ARCHITECTURE.md` 中为 0

## 8. 自检与评审演练

- [x] 8.1 条款抽查 10 条（`A4`、`A6`、`P1`、`P2` 各至少 2 条）：逐条指出真实出处文件与行号；验证：任一条指不出出处即重写该条
- [x] 8.2 篇幅与可判定性检查：全文 ≤220 行、【强制】≤55 条、每条 ≤2 行且不含"尽量/注意/合理"；验证：用脚本统计行数与【强制】计数并把结果贴进 PR 说明
- [x] 8.3 CR 演练：用 `echannel-agent-rdmp` 的 `RequirementService` 按规约输出一次三段式评审（阻断项/建议项/项目约定项），每条带 `文件:行号` + 条款号；验证：能产出 ≥1 条真实建议项且编号引用成立，演练记录存入 `openspec/changes/add-dev-standards/` 或 PR 描述

## 9. 收尾

- [x] 9.1 跑 `openspec validate add-dev-standards`；验证：无 error（warning 需说明）
- [x] 9.2 提交为单个文档 commit（不含任何代码改动）；验证：`git show --stat` 只含 `SKILL.md`、`.gitignore`、`CLAUDE.md`、`ARCHITECTURE.md`

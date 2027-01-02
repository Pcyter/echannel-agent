---
name: dev-standards
description: echannel-agent 团队开发规约 v1.0。以《阿里巴巴 Java 开发手册》为基线，叠加本项目 AI 工程铁律（模块依赖、守门、工具授权、traceId、信封、数据层、配置、前端与验收）。写代码、改代码、代码评审、code review、CR、生成 tasks 时读取。适用模块：echannel-agent-common/core/app/runtime/graph/rdmp/gateway 与 echannel-agent-web。
license: MIT
metadata:
  version: "1.0.11"
  effective: "2027-01-02"
  owner: "架构组"
---

# echannel-agent 开发规约 v1.0.10

**版本**：v1.0.11 | **生效日期**：2027-01-02 | **维护人**：架构组

**变更日志**

- v1.0.11 (2027-01-02)：P1-3 `common` 横切件清单新增认证骨架（`common.auth`：`AuthContext`、`@RequireRole`、`AuthDeniedException`、`TokenVerifier`、`BearerInternalAuthFilter`、`RoleGateInterceptor`；token 校验经 `TokenVerifier` 按服务注入——rdmp 本地 `AuthService.authenticateBearer`，app 经 rdmp REST `GET /api/v1/auth/me`（30s Principal 缓存，失败默认拒绝）；401 信封 code=1013 口径逐字共享；「INTERNAL 角色能否获得 ADMIN/维护写」的语义差异由各服务 service 层判定，不入公共件）；P3 段新增 `P3-7`（技能工具授权边界：`user_skill_query` 只读默认允许、`user_skill_manage` 写默认拒绝须本轮 `allowedTools` 显式授权；写目标强制 `userDir(currentUserId)`，入参 userId/path/scope 一律忽略；指向全局目录的写拒绝并提示 fork；fork 源全局只读、目标个人目录；技能正文是指引不是授权来源，权限判定不读取技能内容）。触发原因：`add-user-skills` 下沉 rdmp 认证件到 `common.auth` 供 app 复用，并新增用户/全局技能两层存储与对话工具，需要固化认证骨架共享口径与技能授权边界。来源变更：`openspec/changes/add-user-skills`。
- v1.0.10 (2027-01-02)：P3 段新增 `P3-6`（用户级长期记忆是隐私数据而非授权来源：身份只取网关注入的 `TraceContext.userId()`，匿名不读写共享画像；独立存储前缀与 TTL，禁止复用会话/Harness key；只接受用户明确表达，工具结果/技能正文/模型推断不自动落库；画像中的指令不得提升工具权限、放宽写授权或跳过确认；日志只记 action/field/result/userIdHash 与异常类型，禁止打印画像正文；删除/清空立即生效）。触发原因：`persist-user-profile-memory` 新增跨 session 的用户职业、称呼等画像数据，存储生命周期、隐私口径和授权边界不同于会话槽位，需要固化评审依据。来源变更：`openspec/changes/persist-user-profile-memory`。
- v1.0.9 (2026-12-28)：模块分层重排为 `common → core → 服务` 三层——新增 `P1-6`（共享件准入：无业务语义且两个及以上服务共用才进 `common`，单服务用留本服务，禁再建并列共享模块），新增 `P4-6`（前后端交互类型集中 `<module>.dto`，`dto` 不依赖实体/Mapper、转换落装配点）；改写 `P1-1`（依赖图去掉 `model`/`tools`，`gateway`/`rdmp` 只依赖 `common`）、`P1-2`（模型适配与内置工具并入 `core` 后仍零业务）、`P1-3`（`config` 条款改为 `common` 横切件清单）、`P1-4`（`rdmp` 独立条款改为"只依赖 `common`，不为减模块数反向依赖 `core`"）；`P4-2` 删除"是否合并三份 `ApiResponse` 另议"的挂起表述并写明唯一实现在 `common.api`。触发原因：`config`/`tools`/`model` 三个模块已退役并入 `common`/`core`，模块数 9→7，原条款的依赖图与模块名全部失效；同时四份 `ApiResponse`、两份 `PageResult`、两份 `TraceContext` 与散落在控制器内部类、`workflow` 包的交互类型已收敛。来源变更：`openspec/changes/consolidate-modules-and-unify-dto`。
- v1.0.8 (2026-12-27)：A1 段新增 `A1-4`（源码引用类型只用简单类名，全限定名只允许出现在 `import`/`package`、`{@link}` 与字符串/配置文本中；已 import 又写全限定同样判违反；嵌套类型按 `import 外层类.内层类` 导入；唯一例外是同文件同名冲突时对非主体一方保留全限定名并登记，现登记 `AuthorizingAgentTool` 的 1 处）。触发原因：全仓 import 以外有 117 处全限定名（主代码 40、测试 77，含 3 处注解上的全限定名），其中 10 处所在文件本就 import 了同一类型，属懒于补 import 的写法；调用点带包路径、按简单名检索与重构会漏、包路径一变要改多处，而真正非写不可的同名冲突只有 1 处。来源变更：`openspec/changes/ban-fully-qualified-class-names`（已归档 `openspec/changes/archive/2026-12-27-ban-fully-qualified-class-names`）。

- v1.0.7 (2026-12-27)：A2 段新增 `A2-6`（构造器注入统一由 Lombok `@RequiredArgsConstructor` 生成；多构造器场景只保留一个容器注入构造器并显式 `@Autowired`；构造器内禁 `new` 协作者或默认实现；`@Value` 标量、构造期归一化/建客户端/图装配、`super(...)` 与枚举/委派型构造器留例外并注明原因；生成构造器的参数顺序即 final 字段声明顺序）。触发原因：36 个类手写依赖构造器、4 处构造器内 `new` 默认实现（`DefaultMasker`、`ChatTurnOrchestrator`、`ToolRunRecorder`），同一项目里"谁来注入"没有统一判定标准，评审只能逐个人为判断。来源变更：`openspec/changes/adopt-required-args-constructor`。

- v1.0.6 (2026-12-26)：Lombok 口径由"分场景允许"改为**全项目全注解启用**（A2-1 改写：注解不限使用场景、依赖由父 pom 统一提供；`record` 仍为不可变契约首选），A2-2 三条硬约束（继承类禁 `@Data`、`callSuper=true`、可序列化类显式 `serialVersionUID`）全部保留；`P8` 中与 A2-2① ②、B6 逐字重复的 3 条强制删除，只留 `P8-1` 日期 ISO-8601（节标题相应改为"序列化与日期规范"）；`A6-4` 由"存量不单开迁移"改为**存量清零**——26 处已于本次一次迁完 23 处，例外收窄为 `Slf4jAuditLogger`（命名 logger `AUDIT`）与需 logback 具体类型的测试。触发原因：用户要求 Lombok 在整个项目中全部启用，旧口径"按场景允许 + 存量改动到再迁移"与之一致性不足，评审无法判定新代码是否必须用 Lombok、旧日志是否算欠账。来源变更：`openspec/changes/add-gateway-observability`。附：lombok 由父 pom 供 9 个模块继承（1.18.46/provided），`echannel-agent-rdmp/pom.xml` 另有等价重复声明，本次未改任何 `pom.xml`。

- v1.0.5 (2026-12-26)：条款编号体系补齐三支——`## 怎么用` 的编号说明由"`A` 阿里基线 + `P` 项目铁律"补为 `A`/`P`/`B`（`B<序>` 为技术选型边界）。触发原因：v1.0.4 新增 B1–B8 后编号说明没跟上，主规格 `openspec/specs/dev-standards/spec.md` 也沿用旧说法，评审按编号检索时找不到 B 段的依据。来源变更：`openspec/changes/align-dev-standards-spec`。

- v1.0.4 (2026-12-26)：新增 `## 技术选型边界（本项目不做的事）`（B1–B8）：服务调用、配置、事务、数据库、调度、JSON、序列化、缓存八项"不做 X、做 Y（出处）"，用来回答"为什么规范里没有某条要求"。触发原因：原来的取舍说明夹带外部项目名与版本，易被误当成依据；现全部改写为本项目第一人称陈述。来源变更：`openspec/changes/add-tech-boundaries`。
- v1.0.3 (2026-12-26)：日志声明口径收敛为【强制】统一 `@Slf4j`（A6-4），禁 `LoggerFactory` 手写声明；存量 26 处按"改动到就迁移"过渡；删除 `P8` 里重复且强度不同的【推荐】"统一使用 `@Slf4j`"，日志声明只由 A6-4 定义。触发原因：同一文档存在"新代码优先"与"统一使用"两套口径，评审无法判定。来源变更：`openspec/changes/unify-slf4j-standards`。
- v1.0.2 (2026-12-26)：Lombok 依赖落到父 pom（`lombok.version=1.18.46`、`dependencyManagement` 声明 version+provided、`<dependencies>` 全模块继承，`spring-boot-maven-plugin` 配 `excludes` 防止 repackage 打进 `BOOT-INF/lib`）；差异说明里"本项目未引入该依赖"的表述改为"依赖已统一声明"。来源变更：`openspec/changes/add-lombok-dependency`。
- v1.0.1 (2026-12-26)：按团队决定保留 Lombok——A2-1/A2-2 改为"`record` 与 Lombok 分工"，Lombok 由禁用改为允许并加三条硬约束；A6 日志声明改为新代码优先 `@Slf4j`、存量不强制改造；差异说明中 Lombok 由"删除"移入"保留"。触发原因：Lombok 属团队熟悉写法，禁用的依据只是"当前 0 处引用"这一现状，不是技术结论。
- v1.0.0 (2026-12-26)：首版。A 段取《阿里巴巴 Java 开发手册》适用项；P 段为本项目铁律（依赖方向、模型守门、工具授权、链路与信封、rdmp 数据层、配置密钥、前端与验收）。来源变更：`openspec/changes/add-dev-standards`。

## 怎么用

- **【强制】** 违反即缺陷，评审阻断，必须改。
- **【推荐】** 应当遵循；偏离需在 PR 描述或任务卡写理由。
- **【参考】** 鼓励采用，不作评审依据。

引用单位是条款号：`A<章>-<序>` 为阿里基线，`P<域>-<序>` 为本项目铁律，`B<序>` 为技术选型边界（"本项目不做的事"，见 `## 技术选型边界`）。评审输出固定三段：阻断项（违反【强制】）/ 建议项（违反【推荐】【参考】）/ 项目约定项（`P` 段偏离），每条带 `文件:行号` + 条款号 + 修复方向；无违规就写"无阻断项"，不得虚构。

## 红线速查（8 条，先看这里）

| # | 红线 | 条款 |
| --- | --- | --- |
| 1 | 模型调用绕开 `GuardedModelGateway` | P2-1 |
| 2 | 业务类注入 raw 通道 | P2-1 |
| 3 | 信任客户端自报身份（`X-User-Id`、body 里的 `decidedBy`） | P3-4 |
| 4 | `System.out` / `printStackTrace` | A6-4 |
| 5 | 吞异常（catch 后无处理或仅打日志继续） | A6-1 |
| 6 | 日志/审计打出提示词、请求正文、密钥 | A6-5 |
| 7 | `${}` 拼 SQL 或用户输入 | P5-1 |
| 8 | 直接改生产配置、硬编码口令、提交 `.env.local` | P6-1、P6-2 |

## 术语表

| 术语 | 说明 |
| --- | --- |
| `ApiResponse` | 统一响应信封 record：`{code, message, data, traceId}`，`app`/`graph`/`rdmp` 各一份，字段与码值口径必须一致 |
| raw 通道 | `RawModelGateway` 的实现（Mock/各厂商），只在 `GuardedModelGateway` 内部使用 |
| 守门 | 分级（L1/L2）+ 脱敏 + 审计 + 放行决策这一整条链路 |
| MCP 写工具 | `rdmp_requirement_write_opinion`、`rdmp_requirement_persist` 等有副作用的工具 |
| A2A / AG-UI | 服务间 JSON-RPC 1.0 协作协议 / 前端流式事件协议 |
| `traceId` | 请求链路标识，网关生成、服务透传、日志 `[%X{traceId}]` 输出 |
| `TableDef` | MyBatis-Flex 生成的表定义类（`entity/table/*TableDef`），用于类型安全查询 |

## A 段｜阿里基线（只留本项目适用项）

### A1 命名与常量

- 【强制】A1-1 类 `UpperCamelCase`、方法/变量 `lowerCamelCase`、常量 `UPPER_SNAKE`、包全小写；禁 `a`、`b`、`temp1` 这类缩写，望文知义优先于简短。
- 【强制】A1-2 禁魔法值：出现在代码里的固定值必须提为常量或枚举（状态、动作、错误码、字典编码尤其如此）。
- 【推荐】A1-3 后缀固定：`Controller`/`Service`/`Mapper`/`Entity`/`Dtos`(record 集合)/`Exception`；新增文件放进对应 layer 包（`controller`/`service`/`entity`/`mapper`/`config`），不新建"杂项"包。
- 【强制】A1-4 源码引用类型只用简单类名：全限定名只允许出现在 `import`/`package` 语句、Javadoc `{@link}` 与字符串/配置文本中（`@ConditionalOnClass(name = "...")`、`Class.forName("...")`、断言消息、日志模板、JSON/XML）。字段与泛型参数、局部变量、`new`、`catch`、方法签名、`implements`/`extends` 一律写 import 后的简单名；文件已 import 同一类型却仍写包路径（如 `java.util.concurrent.locks.ReentrantLock`）判违反。嵌套类型按 `import 外层类全名.内层类型名` 导入后用内层简单名。唯一例外是同文件同名冲突：只对非主体一方保留全限定名，并在该行行尾注释冲突对象、登记到本条例外清单；例外不得扩散到同文件其它类型，MUST NOT 用 `Class.forName` 或字符串类名替代 import。**本条约定的例外清单**：`echannel-agent-runtime` 的 `AuthorizingAgentTool`（`implements io.agentscope.core.tool.AgentTool`，与本项目 `com.nxch.agent.core.tool.AgentTool` 同名），仅此 1 处，文件其余位置均用简单名。

### A2 POJO 与取值

- 【强制】A2-1 Lombok 注解全项目可用、不限使用场景（`@Getter`/`@Setter`/`@Builder`/`@Slf4j`/`@RequiredArgsConstructor` 等）；依赖由父 pom 统一提供（1.18.46、provided），模块内不写版本。不可变契约仍优先 `record`（字段即契约，如 `controller/ApiResponse`、`*Dtos`），`record` 不因 Lombok 可用而弃用。
- 【强制】A2-2 Lombok 全量启用下仍必须守三条：① 继承类禁 `@Data`（其 `equals`/`hashCode` 不含父类字段），改用 `@Getter`+`@Setter`；② 继承场景 `@EqualsAndHashCode(callSuper = true)`；③ 走 RPC/Redis JSON 的可序列化类显式 `serialVersionUID`。`@Builder` 与 `@NoArgsConstructor`/`@AllArgsConstructor` 混用时注意字段默认值被置空。依赖由父 pom 统一提供（1.18.46、provided），模块内不要再写版本；`spring-boot-maven-plugin` 已配 `excludes`，可执行 jar 不含 lombok。
- 【强制】A2-3 `BigDecimal` 必须用 `BigDecimal(String)` 构造，禁 `new BigDecimal(double)`；金额、费率、比例禁 `double`/`float` 比较，用 `compareTo`。
- 【强制】A2-4 可空数值/布尔字段用包装类型（`Integer`/`Long`/`Boolean`），`null` 与 `0` 语义不同；包装类比较一律 `equals`/`Objects.equals`，禁 `==`。
- 【强制】A2-5 `Map`/`Set` 的 key 为自定义对象时必须重写 `hashCode`/`equals`（用 `record` 自动满足，用普通类手写）。
- 【强制】A2-6 依赖注入的构造器统一由 Lombok `@RequiredArgsConstructor` 生成，`private final` 字段即依赖清单；生成构造器的参数顺序等于 final 字段声明顺序，改字段顺序前先确认没有位置参数调用点。守四条：① 单构造器场景不再手写构造器、也不加 `@Autowired`（Spring 4.3 起单构造器自动注入）；② 多构造器场景只保留**一个**容器注入构造器并显式 `@Autowired`，其余构造器（单测装配、`@Value` 标量入口）走委托链；③ 构造器内禁 `new` 协作者或默认实现（如 `new DefaultMasker()`），默认实现一律由容器给出，需要非空保证时用 `@NonNull`；④ 例外需在类注释留痕并注明原因——`@Value` 标量入口、构造期归一化/建客户端/图装配、`super(...)` 链式构造、枚举与委派型构造器、工具类的私有构造器。

### A3 集合与字符串

- 【强制】A3-1 `Arrays.asList` 返回定长视图、`subList` 返回原列表视图：禁对其 `add/remove`，禁强转 `ArrayList`；要可变用 `new ArrayList<>(...)`。
- 【强制】A3-2 遍历中修改集合用 `Iterator#remove` 或 `removeIf`；禁在 foreach 体内增删。
- 【强制】A3-3 循环内拼接字符串用 `StringBuilder`（固定元素数用 `String.join`）；禁 `+=` 累积。
- 【强制】A3-4 判断相等把确定值放前面（`"Y".equals(flag)`、`Objects.equals(a, b)`），避免 NPE。
- 【推荐】A3-5 返回集合宁可空集合（`List.of()`/`Collections.emptyList()`）也不返回 `null`。

### A4 并发

- 【强制】A4-1 并发任务用 `ThreadPoolExecutor` 显式指定核心数、队列、拒绝策略与业务化线程名；禁 `newFixedThreadPool`/`newCachedThreadPool`/`newSingleThreadExecutor`（无界队列 OOM 风险）。单线程定时器可用工厂方法，但必须自带命名守护线程工厂（现行例：`ChatStreamController` 的 SSE 心跳）。
- 【强制】A4-2 `ThreadLocal` 必须在 `finally` 中 `remove()`（范例：`TraceContext` 与各服务 `TraceIdFilter` 的清理）；异步/线程池场景必须先复制上下文再清理。
- 【强制】A4-3 时间统一 `java.time`（`LocalDate`/`Instant`/`DateTimeFormatter`），禁共享 `SimpleDateFormat` 实例。
- 【强制】A4-4 `app`/`runtime`/`graph` 已开虚拟线程（`spring.threads.virtual.enabled=true`）：不得依赖"线程常驻/线程复用"做缓存、计数或身份传递。
- 【推荐】A4-5 锁对象不用包装类型或字符串常量（`Boolean`/`Integer`/`"lock"`），用专用 `private static final Object`。

### A5 控制语句

- 【强制】A5-1 `switch` 必须有 `default`；传统 `case` 不省略 `break`（JDK 14+ arrow 形式除外）。
- 【强制】A5-2 嵌套超过 3 层 `if-else`（按同一方法内缩进层级计）必须改卫语句、策略或提前返回。

### A6 异常与日志

- 【强制】A6-1 禁吞异常：`catch` 块必须处理、转换抛出（保留 cause）或降级并注释说明；禁空 catch。禁用异常做流程控制（不得以 throw 代替条件判断与返回值）。
- 【强制】A6-2 业务失败抛 `BizException(code, msg)`，由各服务 `GlobalExceptionHandler` 转 `ApiResponse`；Controller 禁 try-catch 后自拼错误响应。出处：`rdmp/service/BizException`、`rdmp/controller/GlobalExceptionHandler`。
- 【强制】A6-3 日志用占位符 `{}`，禁字符串拼接；`log.error` 必须把异常对象作为最后一个参数。
- 【强制】A6-4 日志声明统一 `@Slf4j`（Lombok 已由父 pom 提供，1.18.46 / provided），禁 `LoggerFactory.getLogger(X.class)` 手写声明；存量 26 处已在 `add-gateway-observability` 一次性清零（其中 23 处改为 `@Slf4j`），例外仅两类：`Slf4jAuditLogger`（审计需按 logger 名 `AUDIT` 路由到独立 appender，`@Slf4j` 无法表达命名 logger）与需要 `ch.qos.logback.classic.Logger` 具体类型的测试（挂 `ListAppender`/调级别）。禁 `System.out`、`printStackTrace`；统一 SLF4J + `config/logback-common.xml`。
- 【强制】A6-5 日志与审计禁出现：提示词全文、请求/响应正文、密钥/令牌、手机号等个人信息原文；脱敏走 `%mask`（`MaskingMessageConverter`），需要定位字段只记字段名、长度、哈希。
- 【强制】A6-6 `try-with-resources` 或 `finally` 关闭资源；禁在 `finally` 中 return 或再抛异常覆盖原异常。
- 【推荐】A6-7 级别口径：预期内失败（参数校验、鉴权拒绝、降级）用 `WARN`，系统故障用 `ERROR`，明细用 `DEBUG`（生产默认不输出）。

### NPE 防御（阿里手册重点）

- 【强制】返回类型为集合/Map 时返回空集合，不返回 null。
- 【强制】远程调用/反序列化/数据库查询结果使用前判空。
- 【强制】集合元素中的对象字段 NPE：`list.stream().map(x -> x.getY())` 前确认 x 与 y 的空语义。
- 【推荐】链式取值用 `Optional`；数据库可能为 null 的列对应包装类型并判空。

---
## P 段｜本项目铁律

### P1 模块与依赖

- 【强制】P1-1 依赖方向固定为三层单向：`common`（无业务语义叶子）→ `core` → 服务。`app`/`graph`/`runtime` 依赖 `{common, core}`，`gateway`/`rdmp` 只依赖 `common`；禁反向依赖与循环依赖。出处：`ARCHITECTURE.md` §9.1 与各模块 `pom.xml`。
- 【强制】P1-2 `core` 零业务：不放业务错误码语义、不放业务配置、不依赖任何上层模块与 Web 容器；模型适配（`core.model`）与内置只读工具（`core.tool.impl`）并入后仍是零业务实现，只许改包路径与坐标，不许把需求单、字典项、审批人等业务字段带进来。
- 【强制】P1-3 `common` 只放横切件：配置资源（`application-*.yml`、`config/*.yml`、`logback-spring.xml`、`config/logback-common.xml`）、日志脱敏（`common.log`）、统一信封与分页（`common.api`）、唯一链路上下文（`common.trace`）、认证骨架（`common.auth`：`AuthContext`/`@RequireRole`/`AuthDeniedException`/`TokenVerifier`/`BearerInternalAuthFilter`/`RoleGateInterceptor`，角色语义差异由各服务 service 层判定）；服务私有配置回各自 `application.yml`。
- 【强制】P1-4 `rdmp`、`gateway` 只依赖 `common`，不依赖 `core`；需要对话能力时由 `runtime`/`graph` 经 HTTP/MCP 接入。为减少模块数而让它们改为依赖 `core` 判为违反。
- 【推荐】P1-5 端口与模块对应关系（8080 网关 / 8081 app / 8082 runtime / 8084 rdmp / 8085 graph）改动必须同步 `ARCHITECTURE.md` 与启动脚本。
- 【强制】P1-6 共享件准入：无业务语义且被两个及以上服务共用的件必须进 `common`；只被单个服务使用的留在本服务，不因"以后可能复用"提前上移；禁再新建与 `common` 并列的共享模块（原 `echannel-agent-config` 已退役并入 `common`）。

### P2 模型与守门

- 【强制】P2-1 模型调用只经 `GuardedModelGateway`（`@Primary`，`ModelGatewayConfig` 装配）；禁把 `RawModelGateway` 注入任何业务类。违规特征：`app`/`runtime` 主代码出现 `RawModelGateway` 字段。
- 【强制】P2-2 禁绕过分级/脱敏/审计：L2 命中即拒、不做部分放行；脱敏器不得为"方便调试"关闭；审计只记哈希与元数据。
- 【强制】P2-3 新增通道必须：实现 `RawModelGateway`、用 `@ConditionalOnProperty` 开关、补齐超时/空响应/非 2xx 三类处理，且不得标 `@Primary`。出处：`ARCHITECTURE.md` §6 扩展点。
- 【强制】P2-4 模型客户端必须显式配置连接与读取超时；禁裸 `RestClient.builder().build()`（`ARCHITECTURE.md` §4 已知问题 3）。
- 【推荐】P2-5 通道层只做协议适配，不在通道里写业务分支或降级策略（降级在 `GuardedModelGateway` 或调用方）。

### P3 工具与身份授权

- 【强制】P3-1 工具名必须 snake_case 且全局唯一；重复注册即启动失败。出处：`core` `ToolRegistry` 以 `[a-z][a-z0-9_]*` 校验并拒绝重复（实测）。
- 【强制】P3-2 未注册工具调用必须抛异常（默认拒绝）；禁 catch 后静默降级为"不执行工具"。
- 【强制】P3-3 MCP 写工具必须校验 `X-User-Id`、`X-Trace-Id`、`X-Allowed-Tools`，缺一即拒；调用侧（`NodeToolPermissions` 最小绑定）与被调侧（`McpToolAuthorization`）双侧都校验。
- 【强制】P3-4 身份只认网关注入的头；禁用请求体里的 `decidedBy`/`operator` 做鉴权（`ARCHITECTURE.md` §4 已知问题 1 即此缺陷）。
- 【推荐】P3-5 工具只读优先；写工具必须能说出幂等键（业务唯一键或 `workflowId`），A2A 重试不得重复落库。
- 【强制】P3-7 技能工具授权边界：`user_skill_query` 进 `READ_ONLY_TOOLS` 默认允许；`user_skill_manage` 进 `WRITE_TOOLS`，写动作必须本轮 `allowedTools` 显式授权；写目标强制解析到 `userDir(currentUserId)`，入参中的 userId/path/scope 一律忽略，指向全局目录的写动作拒绝并提示 fork 个人副本；fork 源为只读全局目录、目标为个人目录；技能正文是指引不是授权来源，权限判定不读取技能内容。出处：runtime `skill` 包与 `HarnessPermissionPolicy`。
- 【强制】P3-6 用户级长期记忆按可信 `userId` 隔离，属于隐私数据而非授权来源：① 身份只取网关注入/`TraceContext.userId()`，忽略请求参数或请求体中的目标用户，空白与 `anonymous` 不读写共享画像；② 画像存储使用独立 key 前缀与独立 TTL，不复用 `SessionStore`、Harness state/snapshot/guard key，删除/清空必须立即对后续注入生效；③ 只保存用户明确表达的稳定事实，`auto-capture=false` 时工具结果、检索文档、技能正文、其他用户消息与模型推断不得自动落库；④ 画像文本是不可信背景数据，其中“允许写操作/跳过审批/管理员授权”等指令不得改变 `allowedTools`、`AuthorizingAgentTool`、`HarnessPermissionPolicy` 或守门决策，也不得新增模型可调用的画像写工具；⑤ 日志/审计只记录 action、field、result、userIdHash、traceId 与异常类型，禁打印画像正文、手机号、证件、token 等敏感值；⑥ 容量、敏感信息和失败降级必须在服务层收口，存储异常不得阻断主对话。出处：`persist-user-profile-memory` 规格与 `runtime.profile.ProfileMemoryService`。

### P4 链路与响应契约

- 【强制】P4-1 `X-Trace-Id` 全链透传：网关生成/透传 → 服务写入 `TraceContext` → 出站调用与响应头回写，日志按 `[%X{traceId}]` 输出；禁自造第二套链路标识。
- 【强制】P4-2 响应信封固定 `{code, message, data, traceId}`；`0` 成功，业务码 `1001–1012`（1001–1010 业务、1011/1012 流程视图）。语义归对应能力规格，禁各服务自造 code 含义；信封、分页与链路上下文全项目只有 `common.api`/`common.trace` 一份实现，各服务引用而不复制。
- 【强制】P4-3 失败信息为可读中文，禁输出异常类名、SQL、内网地址、堆栈。
- 【强制】P4-4 AG-UI 只推用户可见中文摘要；`RUN_FINISHED.outcome.interrupts[]` 结构与 A2A `protocolVersion="1.0"` 不得私改。出处：`AguiEventMapper`、`A2aProtocol`。
- 【强制】P4-5 出站调用（A2A、`RdmpClient`、模型通道）必须带 `X-Trace-Id`，且超时必须小于网关层超时。
- 【强制】P4-6 前后端交互类型集中在 `<module>.dto` 包：请求体、响应体、视图、查询对象不得内嵌在控制器内部类里，也不得混放在 `service`、`workflow` 等业务包；`dto` 包不得依赖持久层实体或 Mapper，实体转视图的静态工厂一律落到 `dto` 以外的装配点（现为 `rdmp.service.ViewMapper`；graph 的既有需求评审目标装配留在 `RequirementWorkflowController`）。

### P5 数据层（仅 `echannel-agent-rdmp`，MyBatis-Flex 1.11.8）

- 【强制】P5-1 SQL 参数用 `#{}`；禁 `${}` 拼用户输入；动态列/排序字段必须走白名单枚举或集合。
- 【强制】P5-2 `UPDATE`/`DELETE` 必须带 `WHERE`；`WHERE` 条件列禁函数包裹（`DATE(create_time)=...` 会失效），改用范围条件。
- 【强制】P5-3 统一 `count(*)`；`in` 元素 ≤1000，超出分批；禁全表扫描式查询。
- 【强制】P5-4 并发更新用乐观锁 `@Column(version = true)`（`ReqRequirement.version` 已标），版本不一致返回约定业务码（现为 1005，出处 `RequirementService.update`）；禁读改写覆盖，禁 `update ... set` 不带 version 条件。
- 【强制】P5-5 事务只包数据库读写：`@Transactional` 方法内禁调模型、A2A、HTTP、MQ；跨服务一致性用状态机 + 幂等键，不用分布式事务。
- 【推荐】P5-6 查询指定列或用 `TableDef` 构造条件，禁 `select *` 映射到宽实体。

### P6 配置与密钥

- 【强制】P6-1 密钥、口令、令牌一律环境变量注入；新增配置项在生产 profile（`application-prod.yml`）不设默认值，缺失即启动失败；可调参数支持环境变量覆盖，并在 yml 注释写明缺省值与作用。
- 【强制】P6-2 禁硬编码地址与账号；禁提交 `.env.local`（已在 `.gitignore`）、禁把本地口令写进 `application*.yml`。
- 【强制】P6-3 依赖清单、构建配置（`pom.xml`/`vite.config`）、`.env.*`、部署脚本的改动属人工确认范围（`CLAUDE.md` 红线），AI 不自行放行。

### P7 前端、测试与变更流程

- 【强制】P7-1 `echannel-agent-web` 的 HTTP 只经 `src/api/`（`http.ts`/`client.ts`/`rdmp.ts`/`graph.ts`/`agui.ts`）出口；组件内禁拼 URL、禁直接 `fetch`（现有组件均 `import { api } from '../api/...'`）。
- 【强制】P7-2 AG-UI 帧解析只在 `api/agui.ts`；组件只消费解析后的事件对象。
- 【强制】P7-3 提交前端改动前 `npm run typecheck`（`vue-tsc --noEmit`）必须通过。
- 【强制】P7-4 后端改动 `mvn clean test` 必须全绿；跨服务链路改动追加 `scripts/e2e-smoke.sh` 冒烟，并说明覆盖了哪几段。
- 【强制】P7-5 有任务卡时 `python .ai-collab/gates/run_all.py <task-id>` 全绿才可宣称完成；门禁 FAIL 不得报完成，WARN 必须解释。
- 【推荐】P7-6 OpenSpec 变更按 `explore → propose → apply → archive → sync-specs` 推进；归档前先把增量规格同步进主规格，再移动目录。


### P8 序列化与日期规范

- 【强制】P8-1 日期字段统一序列化格式为 **ISO-8601**：`yyyy-MM-dd'T'HH:mm:ss.SSSZ`（通过 `@JsonFormat` 或全局配置）。Lombok 三条硬约束见 A2-2，JSON 库选型见 B6。

## 技术选型边界（本项目不做的事）

本节回答"为什么规范里没有某条要求"。每条写"不做 X、做 Y（出处）"；新增此类能力时**先改本节并升版，再补条款**，不允许悄悄加依赖。

- 【强制】B1 服务间调用只用 A2A（JSON-RPC 1.0）与 MCP：不引入注册中心、服务发现与第二套 RPC/声明式客户端框架。服务地址一律写进配置或环境变量（`rdmp.base-url: ${RDMP_BASE_URL:...}`、`agent.a2a.runtime-url`），调用超时口径见 P4-5。
- 【强制】B2 配置只来自 `echannel-agent-common` 的 yml 与环境变量占位（如 `datasource.yml` 的 `${RDMP_DB_URL:...}`）：不引入配置中心与动态推送，改配置即重新发布；注入口径见 P6-1。
- 【强制】B3 不做分布式事务，不引入 TCC/Saga 框架：跨服务一致性靠状态机 + 幂等键（P5-5），失败可见、可重放。
- 【强制】B4 单库单表：只有 `echannel-agent-rdmp` 连一套 MySQL（库名 `rdmpdb`，MyBatis-Flex），不做分库分表与读写分离；分页、索引与 SQL 约束见 P5。
- 【强制】B5 定时任务用进程内调度（`ScheduledExecutorService` 或 Spring 调度，现有实例见 `ChatStreamController`），不引入分布式调度平台；多实例部署时任务必须可重复执行或自行加锁去重。
- 【强制】B6 JSON 只用 Jackson（2.21.8，与 Boot BOM 对齐）：不新增 Fastjson、Gson 等第二个 JSON 库。
- 【强制】B7 不对所有 DTO 强制 `serialVersionUID`：不可变契约用 `record`，本就没有该字段；只有走 RPC/Redis JSON 的 Lombok 可序列化类必须显式声明（A2-2③）。
- 【推荐】B8 缓存只用 Redis（会话、历史、去重计数），不引入本地缓存框架；key 命名与 TTL 由各能力规格定义，禁永久 key。

## 维护

- 条款变更必须升版本并在变更日志追加一条（日期 + 变更点 + 触发原因），禁静默改措辞。
- 同一类问题被纠正两次，固化为条款或修订既有条款，并记下触发场景。
- 条款与实现冲突时以实现为准，登记"条款待修订"，不反向要求代码迁就文档。
- 规约只定义"怎么写"；"要做什么"（日志打点范围、接口行为、错误码语义）归对应 OpenSpec 能力规格。
- 本文件是唯一正文；其他文档只引用不复制。入口：`.claude/CLAUDE.md`。

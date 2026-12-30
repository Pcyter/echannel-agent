# dev-standards Specification

## Purpose

把"本项目代码该怎么写"从个人经验与散落文档，收敛成一份**可判定、可引用、可演进**的开发约束：条款有档位与编号，项目特有条款有代码事实作依据，评审能按编号给出阻断结论，冲突时以代码为准并留痕，且只有一份正文可被 AI 与人都读到。

## Requirements

### Requirement: 条款必须分档且可判定

规约的每条规则 SHALL 归入【强制】【推荐】【参考】之一，并带唯一编号（`A<章>-<序>`＝阿里基线、`P<域>-<序>`＝本项目铁律、`B<序>`＝技术选型边界，形如 `P2-3`、`B4`）。【强制】条款 MUST 能以"是/否"判定，MUST NOT 出现"尽量""注意""合理"等无法判定的表述；无档位的叙述性文字不得写在条款区。

#### Scenario: 评审引用到条

- **WHEN** 评审人指出某处直接 `new RestClient.builder().build()` 调用模型通道
- **THEN** 结论可写成"违反 P2-1（模型必须经 `GuardedModelGateway`）"，被评审人无需再读整篇文档即可定位要求

#### Scenario: 无法判定的规则不入条款

- **WHEN** 待写条款为"日志要写得清晰易懂"
- **THEN** 该句不得以【强制】形式落条款，须改写为可判定条件（如"每条业务日志 MUST 含 `traceId`、业务标识与结果"）或降为【参考】

#### Scenario: 三支编号齐全

- **WHEN** 读者按编号检索规约，依次查 `A6-4`、`P5-4`、`B4`
- **THEN** 三支都能命中：`A` 段为阿里基线、`P` 段为本项目铁律、`B` 段为技术选型边界；编号体系说明与正文实际使用的编号一致，不存在"文档用了某支编号却未在编号体系里声明"的情况

#### Scenario: B 段可被引用为"不做"的依据

- **WHEN** 有人提议引入注册中心或第二套 RPC 框架
- **THEN** 评审结论可直接引用 `B1`（服务间调用只用 A2A 与 MCP），无需另建文档解释为何不做

### Requirement: 项目条款须锚定可核对的代码事实

凡描述本项目技术栈、模块边界、既有约定的条款，SHALL 在条款后给出可核对的出处（类名/文件路径/配置项/实测统计）。规约 MUST NOT 写入与代码事实冲突的规则；"允许但有约束"的项（Lombok 注解体系、`@Data` 继承限制）与"不适用"的项（`serialVersionUID` 用于 record、声明式 RPC 客户端契约版本、Fastjson 禁令）MUST 分别标注，不得混为一类，也不得留白让读者自行猜测。

#### Scenario: 栈事实有出处

- **WHEN** 读者读到"可变 POJO 可用 Lombok `@Getter`/`@Setter`，继承类禁 `@Data`"
- **THEN** 条款给出可核对依据（父 `pom.xml` 的 `lombok.version=1.18.46`、`dependencyManagement` 中 `scope=provided`、`spring-boot-maven-plugin` 的 `excludes`，以及 A2-2 三条硬约束），并说明依赖由父 pom 统一提供、模块内不得再写版本

#### Scenario: 依赖引入状态随事实更新

- **WHEN** 依赖从"未引入"变为"已由父 pom 统一引入"（或反向变化）
- **THEN** 主规格中描述该依赖状态的表述 MUST 在同一次变更内同步，MUST NOT 保留"当前未引入"之类的过期结论

#### Scenario: 不照搬不存在的技术

- **WHEN** 从同集团其他项目的规约迁入"`serialVersionUID` 必须显式声明"或"声明式 RPC 客户端接口必须带版本号"
- **THEN** 该条不得以【强制】形式出现在本规约，须替换为本项目等价约束（如 record 无此字段、服务间走 A2A）或明确标注不适用

#### Scenario: 允许项不被误当禁用

- **WHEN** 评审人看到新代码使用 `@Slf4j`
- **THEN** 不得以"本项目禁用 Lombok"为由判为阻断：`@Slf4j` 是 A6-4 的强制口径，只按 A2-2 的三条硬约束检查（继承类是否用 `@Data`、`@EqualsAndHashCode` 是否 `callSuper = true`、可序列化类是否声明 `serialVersionUID`）

### Requirement: 评审结论按编号分类输出

依据本规约执行代码评审时，输出 SHALL 分为**阻断项**（违反【强制】）、**建议项**（违反【推荐】/【参考】）、**项目约定项**（模块边界、信封、守门、授权等 `P` 系列偏离）三段，每项 MUST 带 `文件:行号`、条款编号与修复方向。无问题时 MUST 明确说明"无阻断项"，MUST NOT 虚构问题凑数。

#### Scenario: 阻断项格式

- **WHEN** 某 Controller 自行 `try-catch` 后手工拼装响应体并吞掉异常
- **THEN** 输出阻断项：`XxxController.java:42`、违反 `A6-3`（业务异常交统一处理器，禁止吞异常）、建议改为抛 `BizException`

#### Scenario: 通过即通过

- **WHEN** 被评审改动未违反任何【强制】条款
- **THEN** 输出"评审通过，无阻断项"，可附建议项，但不得为凑满篇幅编造违规

### Requirement: 冲突以代码为准并留痕

当条款与现有实现冲突时，SHALL 以代码实测事实为准：在本次评审或变更中登记"条款待修订"，MUST NOT 以条款名义要求把可运行实现改回文档描述。同一类问题被纠正两次后，MUST 固化一条新条款或修订既有条款，并记录触发场景。

#### Scenario: 文档滞后不反推代码

- **WHEN** 条款称"服务间调用统一走 Feign"，而实现为 A2A JSON-RPC
- **THEN** 以实现为准登记条款修订，不在代码里补一层 Feign

#### Scenario: 重复踩坑升级为条款

- **WHEN** "日志里打印了请求正文"在同一季度被纠正两次
- **THEN** 规约新增一条【强制】条款并在变更日志中记录触发原因

### Requirement: 唯一源且入口可达

规约正文 SHALL 只存在于一个位置（`.claude/skills/dev-standards/SKILL.md`）。其他文档（`CLAUDE.md`、`ARCHITECTURE.md`、任务卡）MUST 只引用不复制正文；从 `.claude/CLAUDE.md` MUST 一步可达该文件；该文件 MUST 被版本库跟踪（`.gitignore` 需显式放行）。

#### Scenario: 入口可达

- **WHEN** 新成员或 AI 工具打开 `.claude/CLAUDE.md`
- **THEN** 其中有一行指向 `dev-standards/SKILL.md`，按其路径可直接打开规约正文

#### Scenario: 不产生第二份正文

- **WHEN** 需要让 `docs/ARCHITECTURE.md` 的读者知道开发约束
- **THEN** 该文档写"开发约束见 `.claude/skills/dev-standards/SKILL.md`"，不粘贴条款清单

#### Scenario: 文件不被忽略

- **WHEN** 在仓库根执行 `git check-ignore -q .claude/skills/dev-standards/SKILL.md`
- **THEN** 命令退出码为 1（未被忽略），且 `git status` 可见该文件为新增或已跟踪

### Requirement: 版本、生效日期与变更日志

规约文件 SHALL 在头部声明版本号（语义化）、生效日期、维护人与变更日志；任何条款的增、删、改 MUST 提升版本号并在变更日志追加一条（日期 + 变更点 + 触发原因）。MUST NOT 静默修改条款措辞。

#### Scenario: 条款变更可追溯

- **WHEN** 将 `P4-2` 的业务码范围从 `1001–1010` 扩到 `1001–1012`
- **THEN** 版本号递增且变更日志新增一条说明范围扩大与原因（Graph 流程视图新增 1011/1012）

#### Scenario: 版本与内容一致

- **WHEN** 打开文件头部
- **THEN** 可见版本、生效日期、维护人三项齐全，且变更日志最新条目日期不晚于文件最后修改所对应的变更

### Requirement: 边界不与在飞能力重复定义

规约 SHALL 只定义"怎么写"，MUST NOT 定义某项能力"要做什么"——日志打点范围、接口行为、错误码语义的变更仍由其对应的 OpenSpec 能力规格负责。规约引用这些能力时 MUST 以"见对应规格"方式指向，不复制其要求。

#### Scenario: 日志范围不越界

- **WHEN** 规约涉及"哪些业务节点要打日志"
- **THEN** 规约只写写法约束（占位符、`traceId`、禁打印正文），并指向 `ops-observability` 规格，不在此列出节点清单

#### Scenario: 错误码语义归规格

- **WHEN** 新增一个业务错误码
- **THEN** 语义与触发条件写入对应能力规格，规约只在 `P4` 说明"码值范围与信封字段"这一写法约束

### Requirement: 构造器注入由 Lombok 生成

依赖构造器 SHALL 由 Lombok 生成：字段声明为 `private final`，类上标 `@RequiredArgsConstructor`，MUST NOT 再写逐字段赋值块。同一声明存在多个构造器时，MUST 只在容器注入的那个构造器上保留 `@Autowired`。构造器体 MUST NOT `new` 协作者或默认实现。生成构造器的参数顺序即 final 字段声明顺序。

#### Scenario: 单构造器组件

- **WHEN** 新增或改造一个只有一个依赖构造器的 Spring 组件
- **THEN** 该类标 `@RequiredArgsConstructor`、字段为 `private final`、无手写赋值块、无 `@Autowired`（Spring 4.3 起单构造器自动注入）

#### Scenario: 多构造器共存

- **WHEN** 类同时保留容器注入构造器与单测重载构造器
- **THEN** `@Autowired` 只标在保留的生产构造器上，容器启动不出现 "No default constructor found"；MUST NOT 把 `@Autowired` 挂到 Lombok 生成的全字段构造器上（那会要求容器注入 `LongSupplier`、`boolean`、`Executor`、`Function` 等非 bean 参数）

#### Scenario: 构造器内实例化协作者

- **WHEN** 评审发现构造体里 `new` 了一个协作者或默认实现
- **THEN** 判为缺陷并要求改为容器注入：默认实现由容器给出，需要非空保证时把该字段标 `@NonNull`，MUST NOT 保留 `x == null ? new X() : x` 式回退；容器确实没有该 bean 时按"例外需留痕"处理，不得静默保留

#### Scenario: 例外需留痕

- **WHEN** 构造参数是 `@Value` 标量，或构造器含归一化、HTTP 客户端构建、工具注册等副作用
- **THEN** 允许保留手写构造器，但 MUST 在类注释或变更的例外清单里写明原因，且不得残留可被生成的纯赋值块。本项目既有例外：`A2aTaskStore` 的 `@Value` 标量入口，`A2aTaskStore` 的建目录副作用

#### Scenario: 参数顺序错位

- **WHEN** 字段声明顺序与既有构造器参数顺序不一致
- **THEN** 必须先调整字段顺序使其一致再替换，MUST NOT 依赖同类型参数的相对位置，避免调用点静默错位

### Requirement: 类型引用一律经 import 引入

Java 源码（含测试）引用类型时 SHALL 只写简单类名，全限定名仅允许出现在 `import`/`package` 语句、Javadoc `{@link}` 与字符串/配置文本中。MUST NOT 在字段类型、泛型参数、局部变量、`new`、`catch`、方法签名、`implements`/`extends` 等类型位置写包路径。文件已 import 同一类型时，正文里的包路径限定同样判违反。对应条款 `A1-4`【强制】。

#### Scenario: 新代码用到 JDK 或框架类型

- **WHEN** 新写代码需要 `java.util.List`、`java.time.Duration`、`org.springframework.http.HttpMethod` 等类型
- **THEN** 在 import 区按字母序补 `import`，正文写 `List`、`Duration`、`HttpMethod`；评审不因"只出现一次"而允许正文写包路径

#### Scenario: 已 import 却仍写全限定

- **WHEN** 某文件 import 区已有该类型，正文却写成 `com.nxch.agent.core.runtime.Evidence` 或 `java.util.concurrent.locks.ReentrantLock`
- **THEN** 判为违反本条（冗余限定），要求删除包路径改简单名；不得以"与 import 指向同一类型"为由判为等价写法

#### Scenario: 嵌套类型按外层类导入

- **WHEN** 需要引用另一类的公开嵌套类型（如协议类 `A2aProtocol` 里的 `RequirementAnalysis`）
- **THEN** 写成 `import com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis;` 后在正文用内层简单名，MUST NOT 在正文写 `A2aProtocol.RequirementAnalysis`

#### Scenario: 字符串与配置里的类型名不判违反

- **WHEN** 类名只出现在字符串或配置文本中，如断言消息、日志模板、`@ConditionalOnClass(name = "...")`、`Class.forName("...")`、JSON/XML 配置
- **THEN** 不判违反本条；但 MUST NOT 为规避 import 把正常类型引用改成字符串再反射取用

#### Scenario: 存量按本条归零

- **WHEN** 按本条复核全仓 Java 源码
- **THEN** 除已登记的冲突例外外，import 区以外的类型位置无全限定名命中（复核表达式：行首非 `import`/`package`、且包路径不在引号内、并覆盖 `@<包>.<类>` 注解形态），命中数 MUST 为 0

### Requirement: 同名冲突例外须留痕登记

同一文件同时使用两个不同包的同名类型时，SHALL 只对非主体一方保留全限定名，并在该行行尾注释说明冲突对象，同时登记进规约例外清单。MUST NOT 因一处冲突把整个文件改为全限定写法，MUST NOT 靠反射或字符串类名绕过本条。

#### Scenario: 真同名冲突

- **WHEN** 一个类既要实现 agentscope 的 `AgentTool`，又要以本项目的 `AgentTool` 作为字段类型
- **THEN** 允许其中一处保留全限定名，行尾注释 `// 与本项目 com.nxch.agent.core.tool.AgentTool 同名`，并在规约例外清单登记该文件与位置

#### Scenario: 冲突不得扩散

- **WHEN** 文件内已有一处同名冲突例外
- **THEN** 同文件其余类型仍 MUST 用 import 后的简单名；评审不得以"本文件已有例外"为由放过新增的全限定名

#### Scenario: 不得用反射绕行

- **WHEN** 作者以"避免 import 冲突"为由改用 `Class.forName` 或字符串类型名完成正常依赖引用
- **THEN** 判为违反；冲突场景只允许"保留一处全限定名 + 注释 + 登记"这一种处理方式

#### Scenario: 例外清单随代码同步

- **WHEN** 冲突因依赖升级或重构消失（同名类型不再共用），或新增第二处冲突
- **THEN** 例外清单 MUST 在同一次变更内同步：消失的条目删除（或标注已消除），新增的条目登记文件与位置；MUST NOT 保留指向已无冲突代码的过期条目

### Requirement: 模块分层与依赖方向固定

本项目 Maven 模块 SHALL 保持 `common` → `core` → 服务三层单向依赖：`common` 为无业务语义的叶子，MUST NOT 依赖任何本项目模块；`core` SHALL 只依赖 `common`；业务服务 MUST 只依赖 `common`，需要 Agent 能力时方可追加 `core`；`gateway`、`rdmp` MUST NOT 依赖 `core`。模块化单体形态下，`app` 作为唯一聚合组装根，MAY 依赖 `runtime`、`graph`、`rdmp`、`gateway` 等服务模块及其 `common`/`core` 依赖；其他服务之间 MUST NOT 互相依赖，跨服务进程内调用 SHALL 经调用方模块声明的端口接口解耦并由 `app` 装配进程内实现。

#### Scenario: 业务服务需要共享件

- **WHEN** `gateway` 或 `rdmp` 需要一个被多个服务共用的横切件（配置资源、日志脱敏、统一信封、链路上下文）
- **THEN** 该件 MUST 落在 `common`，两个模块只依赖 `common`；不得以"减少模块数"为由让它们改为依赖 `core`

#### Scenario: 依赖方向检查

- **WHEN** 按本条复核模块依赖
- **THEN** `common` 的依赖清单不含任何 `com.nxch:echannel-agent-*` 坐标；`core` 只含 `common`；`runtime`、`graph` 只含 `common` 与 `core`；`gateway`、`rdmp` 只含 `common`；仅 `app` 可额外依赖 `runtime`、`graph`、`rdmp`、`gateway` 作为单体聚合根；任一处出现服务间互相依赖、反向依赖或循环依赖即判违反

#### Scenario: 跨服务进程内调用经端口解耦

- **WHEN** `runtime` 或 `graph` 需要在单体内调用 RDMP 数据面，或 `graph` 需要调用问答运行时
- **THEN** 调用方 MUST 依赖调用方模块声明的端口接口，进程内实现由 `app` 装配；MUST NOT 通过直接依赖被调服务模块的类完成调用

#### Scenario: 能力实现并入核心后仍守边界

- **WHEN** 把模型适配、内置工具等能力实现并入 `core`
- **THEN** 只允许改变包路径与构建坐标，MUST NOT 借此让 `core` 依赖任何业务服务，也 MUST NOT 把业务领域语义（需求单、字典项、审批人等业务字段）带进 `core`

### Requirement: 单体装配不得依赖未解决的 Bean 与路径冲突

模块化单体在 `app` 中装配多个服务模块时，SHALL 显式处理跨模块冲突：服务模块 MUST 为不含独立启动入口的普通 jar，由 `app` 统一扫描装配；同名配置类、同名 Bean（如多个全局异常处理器）与同路径 HTTP 映射 MUST 在装配前重命名、合并或按前缀隔离；单体不得靠复制业务实现或关闭组件扫描来规避冲突。

#### Scenario: 同名 Bean 显式隔离

- **WHEN** 两个模块各自存在简单类名相同的 Bean（例如 `GlobalExceptionHandler`）
- **THEN** 单体启动前通过显式 Bean 名称、合并或隔离处理，应用上下文启动成功且两类异常处理语义各自保留

#### Scenario: 同路径端点按前缀隔离

- **WHEN** 问答运行时与需求工作流各自暴露 `/a2a` 与 `/.well-known/agent-card.json`
- **THEN** 单体中两者映射到互不冲突的模块前缀路径，经旧前缀统一入口对外可达，不出现同一路径双注册

#### Scenario: 独立启动入口不参与单体扫描

- **WHEN** 单体扫描 `com.nxch.agent` 包启动应用并检索各服务模块源码
- **THEN** 仅 `echannel-agent-app` 存在 `@SpringBootApplication` 组装入口，服务模块为普通 jar，不产生重复自动配置或重复组件扫描

### Requirement: 共享件准入与归属

被两个及以上服务共用的横切件 SHALL 放入 `common`，且 `common` MUST NOT 承载业务语义。满足"无业务语义 + 至少两个服务共用"的件 MUST 进 `common`；只被单个服务使用的件 MUST 留在该服务；MUST NOT 再新建与 `common` 并列的共享模块来承载同类内容。

#### Scenario: 新增通用能力

- **WHEN** 新增一个无业务语义、且被 `app` 与 `runtime` 同时需要的类型或资源
- **THEN** 放入 `common` 对应包或 `config/` 资源目录，并在条款后登记出处；不得在 `core` 与 `common` 各留一份

#### Scenario: 只被一个服务使用

- **WHEN** 某类型仅被 `rdmp` 使用
- **THEN** 留在 `echannel-agent-rdmp`；不得因"以后可能复用"提前上移 `common`

#### Scenario: common 不得成为业务垃圾桶

- **WHEN** 有人提议把需求、审批、字典等业务模型放入 `common`
- **THEN** 判为违反：`common` 只承载配置资源、日志脱敏、响应信封、分页、链路上下文等横切件

### Requirement: 前后端交互类型集中于模块 dto 包

每个对外提供 HTTP 接口的模块 SHALL 把请求体、响应体、视图与查询对象集中定义在 `<module>.dto` 包，MUST NOT 内嵌在控制器内部类里，MUST NOT 混放在 service、workflow 等业务包。`dto` 包 MUST NOT 依赖持久层实体或 Mapper；实体到视图的转换 MUST 放在 `dto` 包之外的装配点。

#### Scenario: 新增或修改接口

- **WHEN** 为某模块新增/修改一个 HTTP 接口的入参或出参类型
- **THEN** 类型定义在 `<module>.dto` 包内、文件名体现用途（如 `RequirementDtos`），控制器只引用不内嵌

#### Scenario: 视图对象混入业务包

- **WHEN** 复核发现响应视图类或查询对象类位于 `service`、`workflow` 等业务包（如流程视图的响应体与查询对象）
- **THEN** 判为违反，要求迁入 `dto` 包，调用点同步 import

#### Scenario: dto 引用了实体

- **WHEN** `dto` 包内的类型 import 了实体类或 Mapper，或在其中提供"实体转视图"的静态工厂
- **THEN** 判为违反：转换逻辑迁至 `dto` 包外的装配点，`dto` 只声明字段与校验注解

### Requirement: 响应信封与链路上下文单一实现

统一响应信封（`{code, message, data, traceId}`）、分页结果与链路上下文 SHALL 在 `common` 只有一份实现，各服务 MUST 引用该实现，MUST NOT 复制同形类型。`traceId` 取值 MUST 同时写入日志 MDC，保证 `[%X{traceId}]` 日志占位符在全部服务可用。

#### Scenario: 服务需要返回统一信封

- **WHEN** 任一服务要返回 `{code, message, data, traceId}` 或分页结果
- **THEN** 引用 `common` 的单一实现；不得在服务内新增同名字段结构的副本

#### Scenario: 链路上下文融合

- **WHEN** 多个服务原本各自维护链路上下文（一处只写 ThreadLocal、一处额外写 MDC）
- **THEN** 融合后的唯一实现 MUST 保留 MDC 写入，且启动后任一服务日志行仍能输出非空 `[traceId]`；只保留 ThreadLocal 行为不写 MDC 判为违反

#### Scenario: 配置文本里的类名同步

- **WHEN** 承载日志脱敏的类更换包路径
- **THEN** 引用它的 logback `conversionRule`/`class` 字符串 MUST 在同一变更内同步，并实测 `%mask` 仍能脱敏（不得退化为字面量输出）

# Design

## Context

动机见 `proposal.md - Why`，行为契约见 `specs/ops-observability/spec.md` 与 `specs/rdmp-requirement-management/spec.md`。本设计只解决"怎么落"，并锁定几个会决定成败的现状约束：

- **链路关联已经现成**，不需要新造机制：`TraceHeaderFilter`（gateway，`HIGHEST_PRECEDENCE`）生成/透传 `X-Trace-Id` 并写 MDC；`TraceIdFilter`（rdmp、runtime）透传并回写响应头；`RdmpClient` 与 `HttpJsonRpcA2aClient` 出站时带 `X-Trace-Id`；logback pattern 已含 `[%X{traceId}]`。
- **脱敏是 pattern 级的能力**：`%mask` → `MaskingMessageConverter` → `LogMasker`，只作用于 INFO/WARN/ERROR，DEBUG/TRACE 原样放行；手机号规则还专门放行了紧邻业务 ID 标签的 11 位数字（订单号/需求编号/traceId 等）。
- **落盘已就绪**：`config/logback-common.xml` 提供 CONSOLE + 按天 50MB 滚动 FILE、14 天、1GB 上限，三服务 `<include>` 复用。
- **AUDIT 是另一条通道**：`Slf4jAuditLogger` 以 `key=value` 单行写独立 logger `AUDIT`，只服务 `GuardedModelGateway` 的放行/拒绝决策，本次不动它的口径。
- **日志现状稀薄且分布不均**：rdmp 主代码 37 类 5 处日志（全在 MCP 工具）、gateway 5 类 0 处、app 13 类 14 处、model 17 类 1 处。
- **项目零 Lombok**：日志声明一律 `private static final Logger log = LoggerFactory.getLogger(X.class);`（21 处已如此），本次沿用。

## Goals / Non-Goals

**Goals**

- 让"一次业务操作"在日志里可还原：谁、对哪条需求、做了什么动作、结果如何、耗时多少。
- 让"一次故障"可从日志定位：错误码、异常类型、环节、traceId 齐备，不需要进容器捞堆栈。
- 注释补齐到公共契约层，讲清前置条件、码值、事务边界，而不是复述代码。

**Non-Goals**

- 不新建日志框架、不改 logback pattern、不加 appender、不引入日志聚合/ELK 接入（后续可另开变更）。
- 不引入 Lombok、`@Slf4j` 或任何新依赖。
- 不做"每方法一行"的入门日志与出参全量打印。
- 不改 AUDIT 通道的字段与级别。
- 不动前端代码与控制台日志。

## Decisions

### D1 落点按三层骨架，不逐方法撒点

只在三类位置打日志：

```
+--------------------------------------------------------------+
| 入口层   Controller / Filter                                 |
|          HTTP 结果一行（仅非 2xx 或非 GET，避免刷屏）          |
+--------------------------------------------------------------+
| 领域层   Service 的业务动作（创建/编辑/流转/审批/评论/字典）    |
|          每个动作一条 INFO，含 reqCode、operator、结果         |
+--------------------------------------------------------------+
| 出口层   外部调用（模型通道、A2A、RdmpClient、Redis）          |
|          一条 INFO/WARN，含目标、耗时、成败                    |
+--------------------------------------------------------------+
```

理由：168 个类逐方法撒点会产出大量无检索价值的行，且 level 无法收敛。三层骨架能覆盖"请求进来—业务动作—外部依赖"的排障路径。

- 备选：全仓统一在 AOP 切面里打印 controller 入出参 → 否决。项目未引入 AOP 织入，切面会打印整个请求体（隐私面最大），且无法表达业务语义（"流转 REVIEWING→SCHEDULED"）。
- 备选：只补异常日志 → 否决。现状缺的不是异常日志，而是"正常路径走到哪一步"。

### D2 事件式键值口径，消息内不重复 traceId

统一格式：`事件名 + key=value`，例如

```
requirement.transition reqCode=REQ-20261226-0007 action=approve from=REVIEWING to=SCHEDULED operator=zhangsan version=3 costMs=18
```

- `traceId` 由 pattern 的 `[%X{traceId}]` 输出，**消息内不再重复**（现存 MCP 日志里的 `traceId={}` 保留不动，避免无意义 diff）。
- 业务标识优先用 `reqCode`，同时带 `id`（前端与 DB 都按 id 操作，只给编号会多一次转换）。
- 键顺序固定：`reqCode → action → from/to → operator → 结果字段 → costMs`，便于 `grep 'action=approve'`。
- 备选：中文自然语言句子（贴近现有 `MCP 工具调用 … 命中 3 条`）→ 否决为**新日志**的格式。中文句子无法稳定 grep，也无法按字段聚合；现有中文日志保留。

### D3 级别：INFO 只给结论，明细进 DEBUG，429 按窗口聚合

- `INFO`：业务动作开始/结束的结论、状态迁移、外部调用成败与耗时。
- `DEBUG`：入参摘要、查询条件、上游响应摘要（token 数、是否截断）、跳过原因。
- `WARN`：可恢复降级（历史写入失败、上游不可达已降级、审批被拒）。
- `ERROR`：请求失败且非用户输入错误（未预期异常、持久化失败）。

**限流日志必须聚合**：`RateLimitFilter` 在高频攻击下每次 429 都打一行会把磁盘打满。做法是进程内固定窗口（默认 10 秒）累计被拒次数，窗口结束时打一条 `gateway.rate-limit.rejected count=N windowMs=10000 uri=/api/agent/chat capacity=.. refill=..`。窗口长度与开关走配置项（`gateway.rate-limit.log-window-ms`，缺省 10000），关闭时写 `-1`。

- 备选：每次 429 一条 WARN → 否决，日志放大即等于给自己制造故障。
- 备选：只计数不打日志（靠 Micrometer 指标）→ 否决，本次无指标栈接入计划。

### D4 日志参数只用"不会抛"的值

`specs/ops-observability` 要求日志失败不影响业务。SLF4J 本身不抛，但**参数求值**会抛：把实体对象、`List`、`Map` 直接传给 `{}` 会走 `toString()`，MyBatis-Flex 实体与集合的 toString 都可能触发懒加载或 NPE。

因此：日志参数只允许 `String`/包装类型/已算好的尺寸与耗时；需要打印对象时先取标量（`r.getReqCode()`），不传对象本身。日志调用外不包 `try/catch`——包了反而会吞掉业务异常。

### D5 DEBUG 明细不写个人信息原文

`%mask` 只处理 INFO 及以上，DEBUG 原样放行。所以约定：DEBUG 里需要定位的字段一律写"字段名 + 长度/哈希/掩码"，**不写原文**；确需原文的场景（联调比对）由 `LOG_DIR` 本地开启并自负其责，代码里不留这一路径。

INFO 里写姓名/号码时必须带标签（`姓名=张三`、`电话=138...`），否则 `LogMasker` 的标签规则命中不了，只能靠裸匹配兜底。

### D6 注释：写契约，不写复述

- **类级**：职责一句话 + 边界（管什么、不管什么）+ 关键约束（错误码集合、事务边界、并发假设）。
- **方法级**：只写在公共方法上，内容为前置条件、副作用（写哪张表/发哪个请求）、抛出的错误码；getter、record 访问器、mapper 接口不写。
- **行内**：只写在"读代码会误判"的地方——流转校验链顺序（1001→1002→1008→1005 顺序不可换）、乐观锁 `rows==0` 的第二道判定、脱敏规则顺序、双运行时（A2A/AG-UI）的协议差异。
- 备选：把所有类补成完整 Javadoc → 否决。entity 的 30 个 getter/setter 写 Javadoc 是纯噪音，且会诱导后来者以为注释比代码可靠。

### D7 缺陷修复独立成批，先于日志

`RequirementService.update` 第 136 行的 `if (...) ensureDictCode("REQ_TYPE", type);` 被同行行注释吞掉，编辑需求改类型已不再校验字典。修复动作本身只有一行，但它改变对外可见行为（恢复 1006），因此：

1. 单独一个 commit，先于任何日志改动落地；
2. 同时补 3 个用例：非法 type → 1006 且不落库不写历史；停用项不阻断改标题；合法变更 → version 递增且写 `UPDATE` 历史（对应 `specs/rdmp-requirement-management` 的三个 Scenario）；
3. 批次说明里写明"本次同时修复该回归"，不夹带在日志批次里，保证可单独 revert。

### D8 关键日志用 ListAppender 断言，不靠人眼

在 3 个代表点加日志断言（logback `ListAppender`）：`RequirementService.transition` 的流转日志含 `from/to/reqCode`；`RateLimitFilter` 窗口聚合日志的 `count` 与窗口内实际拒绝次数一致；`GlobalExceptionHandler` 的 ERROR 日志含 `traceId` 与错误码。其余位置以"人工按检索指引跑一遍"验收。

- 备选：全部靠人工看日志文件 → 否决，无人守的约束等于没有，且本次正好要防"注释/日志写歪"这类静默回归。

## Risks / Trade-offs

- **日志量回升**：INFO 打点约 120–160 行、DEBUG 约 40–60 行，生产单请求新增 2–5 行。→ 缓解：入口层只打非 2xx 与非 GET；限流按窗口聚合；DEBUG 默认不落（prod `com.nxch.agent=INFO`）。
- **日志里泄漏个人信息**（最高风险）：`%mask` 只覆盖标签化文本与裸号码形态，姓名/地址漏标签就漏脱敏。→ 缓解：D5 的取值约定 + 3 个代表点的断言 + 上线前用一组含手机号/姓名的样例数据跑一遍，人工核对日志文件。
- **注释与代码脱节**：注释最容易腐烂，本次已遇到"注释吞代码"的实例。→ 缓解：注释只写契约（前置条件/码值/顺序约束），不写实现步骤；批次里加一步"逐文件对照注释与代码是否一致"。
- **限流聚合掩盖单次请求**：窗口内只留一条，单个请求的 traceId 会丢。→ 缓解：聚合日志带最近一次被拒的 traceId 与 uri，需要单请求追踪时临时把窗口设为 0（每条都打）。
- **改动面横跨 6 个模块**：→ 缓解：按 D7 → 领域层 → 入口层 → 出口层 → 注释 分批，每批独立 `mvn test` + 冒烟，任一批回归即单独 revert。

## Migration Plan

无数据迁移、无配置结构变更（仅新增一个可选配置键 `gateway.rate-limit.log-window-ms`，缺省值等于现有行为——不打日志）。

```
批 0  修复 136 行校验 + 3 个用例            (行为变更，独立 commit)
批 1  rdmp 领域层：创建/编辑/流转/审批/评论/字典
批 2  gateway：限流窗口聚合 + 路由转发
批 3  app/model：模型调用、工具调用、会话历史降级
批 4  注释：controller/service/core 端口/model 网关/config
批 5  检索指引 + 全量回归（单测/打包/冒烟/样例数据脱敏核对）
```

回滚：每批一个 commit，回滚即 `git revert <该批>`；批 0 与其余批次无耦合，可单独保留或单独回滚。

## Open Questions

- 429 聚合窗口默认 10 秒是拍的初始值，实际攻击/正常抖动比例要看一周日志再定；这不影响契约与任务拆分，实现时按配置项留口即可。
- 是否把业务日志接入集中式日志平台（ELK/Loki）以及是否需要按 `event=` 建检索索引，属于后续独立变更。

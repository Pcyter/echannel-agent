# Design

## Context（实测锚点）

| 事实 | 证据 |
| --- | --- |
| 无注册中心：服务地址全部走配置/环境变量 | `app/application.yml:71-72` `rdmp.base-url: ${RDMP_BASE_URL:http://localhost:8084}`；`A2aClientConfig.java:22` `@Value("${agent.a2a.runtime-url:http://localhost:8082}")` |
| 无配置中心：配置在 `echannel-agent-config` 的 yml + env 占位 | `config/datasource.yml` `url: ${RDMP_DB_URL:jdbc:mysql://localhost:3306/rdmpdb...}` |
| 单库单表：仅 `rdmp` 用库，MyBatis-Flex | `datasource.yml` 单一 `rdmpdb`；`rdmp` 独有 mapper |
| 无 Seata / XXL-JOB / MQ / Dubbo / gRPC / Fastjson / Gson / Caffeine / ES / Mongo | 全仓 `Seata|xxl|dubbo|grpc|kafka|rocketmq|rabbit|caffeine|elasticsearch|mongodb` 命中 **0**（`nacos` 仅出现在决策记录与工具注释里，非依赖） |
| 无 `@Scheduled`；进程内调度 | `ChatStreamController.java:42-43` `ScheduledExecutorService`（单线程 + 命名守护线程工厂） |
| 跨服务一致性走状态机 + 幂等键 | 已在 P5-5 写明 |

## Goals / Non-Goals

**Goals**：让读者在"找不到某条要求"时能查到本项目为什么不需要它；文字全部第一人称，不引外部项目。

**Non-Goals**：不引任何中间件、不改代码、不新增依赖、不评价其他项目的选型。

## Decisions

### D1 用 `B` 段承载，不塞进 P 段

P 段是"写代码时的铁律"，B 段回答"本项目根本不打算做这件事"。混在一起会让 P 段的条款号膨胀且语义混杂。`B<序>` 单独一段，放在 P8 之后、"维护"之前。

### D2 每条都要能指到仓库里的东西

原文的"删除项"只有名词（Seata、XXL-JOB…），读者无法判断现在靠什么替代。B 段每条必须写"不做 X，做 Y（出处）"：不做分布式事务 → 状态机 + 幂等键（P5-5）；不引注册中心 → 地址走 `${RDMP_BASE_URL}` 等配置项。

### D3 不提 Feign、不提任何项目名

Feign 章节已按团队决定撤掉，本节不再出现该词，也不写"以前从某项目迁移"。服务间调用统一表述为"只用 A2A + MCP，不引第二套 RPC/声明式客户端"。这样读者看到的是本项目的现状与边界，而不是某个历史决策的残影。

### D4 把"补充新能力"的入口写进本节

加一句"新增此类能力时先改本节再补条款"，避免以后有人直接加 Seata/MQ 依赖而没人更新边界说明——这是原文最缺的一条。

## Risks / Trade-offs

| 风险 | 缓解 |
| --- | --- |
| 边界写死会挡住合理演进（如真需要 MQ） | 明确写了变更路径：先改本节并升版，再补条款；不是"永久禁止" |
| 事实会漂移（如以后引注册中心） | 每条都带出处（配置项/文件），漂移时出处先变，便于发现 |
| 与 P 段重复 | B 段只写"不做 + 替代方案"，细则仍归 P 段（如 B7 指向 A2-2③） |

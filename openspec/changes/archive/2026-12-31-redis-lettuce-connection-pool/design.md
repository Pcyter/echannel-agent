# Design

## Context

见 proposal.md「Why」。现状：app 与 runtime 通过 `spring-boot-starter-data-redis` 使用 Lettuce 与 `StringRedisTemplate`（`RedisSessionStore`、`RedisConversationHistoryStore`），连接参数统一在 `echannel-agent-common` 的 `config/redis.yml`（host/port/password/timeout）。Lettuce 连接池需要 `commons-pool2` 才会生效，但当前模块与共享配置均未引入池参数。`HarnessDistributedStoreConfig` 的 Jedis 7.4.1 装配为 AgentScope 扩展契约所需，本次明确不动。

## Goals / Non-Goals

**Goals:**

- 自有 Redis 访问（会话存储、对话历史存储）的连接复用受池管理，容量与等待时间有界且可配置。
- app/runtime 两服务共用同一配置口径，参数可按部署环境覆盖。
- 停机时连接资源随 Spring 容器释放，保持 `server.shutdown: graceful` 行为。
- 升级不触碰存量数据与既有降级契约。

**Non-Goals:**

- 不替换、不排除 Harness 的 Jedis 依赖；不做全仓库 Jedis 移除（见 `echannel-agent-runtime/pom.xml` 中对 agentscope-extensions-redis 的注释约束）。
- 不引入 Redis Cluster/Sentinel/TLS/多 DB 拓扑，不改 Redisson 相关排除策略。
- 不改 `StringRedisTemplate` 的序列化与键格式；不新增自研连接工厂（除非自动配置不满足，见 D3）。

## Decisions

### D1 采用 Spring Boot 自动配置 + `spring.data.redis.lettuce.pool.*`，不自定义 `LettuceConnectionFactory`

Boot 4 的 `spring-boot-starter-data-redis` 已随 BOM 管理 Lettuce 与 Commons Pool2 版本，仅缺 pool2 坐标；自动配置的 `RedisConnectionFactory` 由容器管理销毁，无需手写生命周期代码。备选方案「自写 `LettuceConnectionFactory` @Bean」被否：多一套与自动配置竞争的 Bean，且 Spring Data Redis 连接工厂管理与 `spring.data.redis.*` 配置绑定已覆盖本项目单机连接场景。

### D2 池参数放在共享 `config/redis.yml`，环境变量覆盖，沿用现有安全口径

沿用 `REDIS_HOST/REDIS_PORT/REDIS_PASSWORD` 的注入方式，新增 `spring.data.redis.lettuce.pool`（max-active、max-idle、min-idle、max-wait）与 `shutdown-timeout`，默认值走环境变量占位（如 `${REDIS_POOL_MAX_ACTIVE:16}`），与现网单机 Redis（nxch-center-a1 环境为单实例）匹配。默认取值：max-active 16、max-idle 8、min-idle 2、max-wait 3s（与现有 `timeout: 2s` 量级一致）；生产可通过环境变量调整，不改业务代码。app/runtime 已通过 `spring.config.import` 引入该文件，改动一处两服务生效。

### D3 连接工厂与复用验证以测试固化，不新增生产代码

自有存储已注入同一 `StringRedisTemplate`（共享自动配置的连接工厂），复用关系不需要新代码，改为在 runtime 增加装配断言测试：上下文启动后 `RedisConnectionFactory` 为池化实现、两存储组件注入同一工厂、配置值与环境变量覆盖生效。仅在测试发现自动装配不满足时才考虑显式 `@Bean`（届时回到本设计补充决策）。

### D4 依赖坐标加在两个使用模块，版本交由 Boot BOM

`echannel-agent-app` 与 `echannel-agent-runtime` 各自声明 `org.apache.commons:commons-pool2`（不写版本，由 spring-boot-dependencies 管理），因为只有它们引入 data-redis starter；common 仅放配置文件不加依赖。备选「放父 pom dependencyManagement」不必要：BOM 已管理版本，无需重复锁定；也不放进父 pom 的全局 `<dependencies>`，避免向 gateway/graph/rdmp 等不使用 Redis 的模块传导。

### D5 兼容与回归边界

键前缀（`nxch:agent:session:`/`conv:*`）、v1/v2 编码、TTL、容量淘汰、历史降级（`DataAccessException` 捕获）全部不动；`RedisSessionStoreTest`、`RedisConversationHistoryStoreTest`、`RedisDistributedStoreIntegrationTest`（`AGENT_TEST_REDIS=1` 可选真实 Redis）作为回归门槛。新增测试不依赖真实 Redis 即可跑（mock/上下文装配断言），真实 Redis 验证保持环境变量门控。

## Risks / Trade-offs

- [池化引入 Commons Pool2 后，Lettuce 从单共享连接变为池化连接，极端时序下命令排队行为变化] → 池默认值保守（16/8/2/3s），`max-wait` 有界，超时走既有 `DataAccessException` 路径；上线前用真实 Redis 双副本演练（复用 adopt-harness-agent 的灰度方法）验证会话与历史链路。
- [Boot 4.2.1 对 `lettuce.pool` 属性键与旧版本存在差异（`shutdown-timeout` 语义等）] → 实施任务中先以 `DataRedisProperties` 绑定断言验证属性生效，再落配置；如键名不同以测试实际绑定的为准。
- [私服 `echannel_virtual` 当前不可达，无法本地验证依赖解析与构建] → 依赖树命令已失败（Connection timed out）；实施前需私服恢复或本机缓存已有构件，实施任务首步复跑 `mvn dependency:tree`。
- [runtime 同时保留 Jedis，两客户端并存可能引起混淆] → pom 注释已说明分工；本次保持既有注释口径并在 design/tasks 中再次声明排除范围。

## Migration Plan

1. 依赖与配置落地（D2/D4），本地编译 + 既有测试回归。
2. 新增装配/池参数测试通过后，在测试环境以真实 Redis 验证会话续聊与历史读取（可选 `AGENT_TEST_REDIS=1` 集成测试）。
3. 上线顺序无强制要求（配置兼容存量数据）；回滚即恢复原 `redis.yml` 与 pom，无需数据迁移。

## Open Questions

- 生产环境的实际并发与 Redis 最大连接数（`maxclients`）未量化，默认池值 16/8/2/3s 是否需要按 nxch-center-a1 实测调整 → 上线后按监控（连接等待、池耗尽告警）再调，不影响本次结构与任务。

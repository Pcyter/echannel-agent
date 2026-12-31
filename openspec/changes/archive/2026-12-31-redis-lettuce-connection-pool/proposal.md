# Proposal

## Why

app/runtime 自有的会话与对话历史存储已经通过 `StringRedisTemplate` 使用 Lettuce，但尚未显式引入连接池实现或配置池容量、等待时间。并发读写时缺少可观测、可调整的连接上限与获取等待边界，不利于控制 Redis 连接资源和故障时的线程阻塞。

本变更仅优化项目自有 Redis 代码与公共配置，不改造 AgentScope Harness 分布式底座。

## What Changes

- 为 `echannel-agent-app`、`echannel-agent-runtime` 的自有 Redis 访问补齐 Apache Commons Pool2，使 Spring Boot 自动配置的 Lettuce 连接池真正生效。
- 在共享的 `classpath:config/redis.yml` 中增加 Lettuce 池配置：最大活跃连接、最大/最小空闲连接、获取连接最大等待时间及关闭超时，并允许通过环境变量按部署环境调整。
- 核对自有 `StringRedisTemplate`、`LettuceConnectionFactory` 的装配与生命周期，确保 app/runtime 复用同一连接工厂，关闭服务时释放连接；不新增第二套 Redis 客户端或手工连接管理。
- 保持现有 Redis 键空间、字符串编码、会话 v1/v2 格式、TTL、历史容量策略和异常降级行为不变。
- 增加针对连接工厂/池参数的回归测试，并执行自有会话与历史存储测试及真实 Redis 可选验证。
- 明确排除 `HarnessDistributedStoreConfig`、AgentScope `RedisDistributedStore`、`RedisSnapshotSpec` 及其 Jedis 7.4.1 依赖；本次不追求全仓库移除 Jedis。

## Capabilities

### New Capabilities

- `redis-connection-management`: 约束项目自有会话与对话历史 Redis 访问的客户端、共享连接池、外部配置、资源关闭及兼容边界。

### Modified Capabilities

无。现有会话恢复、历史读写与降级需求不变，本次不修改其业务契约。

## Impact

- **代码模块**：`echannel-agent-app`、`echannel-agent-runtime` 的 Maven 配置与必要的连接配置/测试；`echannel-agent-common` 的 `config/redis.yml`。
- **依赖**：新增由 Spring Boot BOM 管理版本的 `org.apache.commons:commons-pool2`；Lettuce 继续由 `spring-boot-starter-data-redis` 提供。
- **配置**：复用 `REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD` 与 `spring.data.redis.timeout`，新增连接池环境变量；不改变既有连接地址和密码注入方式。
- **运行行为**：仅改变连接复用、容量与等待边界，不改变 HTTP/API、Redis 数据格式、键前缀或业务降级语义。
- **不在范围**：Harness 分布式状态、沙箱快照、执行锁及其 Jedis 客户端；AgentScope/Redisson 扩展；Redis Cluster、Sentinel、TLS 与多数据库拓扑改造。
- **验证前提**：当前执行 Maven 依赖树时，私服 `artifact.nc.rdcloud.4c.hq.cmcc:80` 连接超时；依赖解析与完整构建需在私服可达后复跑。

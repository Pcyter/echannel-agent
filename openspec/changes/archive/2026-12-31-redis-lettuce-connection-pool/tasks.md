# Tasks

## 1. 依赖与配置落地

- [x] 1.1 私服可达后复跑 `mvn -pl echannel-agent-runtime -am dependency:tree "-Dincludes=io.lettuce:*,redis.clients:*,org.apache.commons:commons-pool2"`，确认当前 Lettuce/Jedis/pool2 解析结果并留存输出（此前私服超时失败）
- [x] 1.2 在 `echannel-agent-app/pom.xml` 与 `echannel-agent-runtime/pom.xml` 各自新增 `org.apache.commons:commons-pool2`（版本交由 spring-boot-dependencies 管理），并同步更新 runtime pom 中 agentscope-extensions-redis 排除注释的口径（说明自有存储已池化、Jedis 仍仅服务 Harness）；验证 `mvn -pl echannel-agent-app,echannel-agent-runtime -am test-compile` 通过
- [x] 1.3 在 `echannel-agent-common/src/main/resources/config/redis.yml` 追加 `spring.data.redis.lettuce.pool`（enabled、max-active、max-idle、min-idle、max-wait）与 `lettuce.shutdown-timeout`，默认值走环境变量占位（`REDIS_POOL_MAX_ACTIVE:16` 等，见 design D2），保持 host/port/password/timeout 原样；验证 YAML 可被两个服务的 `spring.config.import` 正常加载（上下文启动测试见 2.1）

## 2. 装配与池参数测试

- [x] 2.1 在 `echannel-agent-runtime` 新增装配断言测试（不依赖真实 Redis，可用 mock Redis 端口或禁用健康检查的上下文切片）：断言容器中的 `RedisConnectionFactory` 为 Lettuce 池化实现、`RedisSessionStore` 与 `RedisConversationHistoryStore` 注入同一 `StringRedisTemplate`/连接工厂；验证 `mvn -pl echannel-agent-runtime test` 通过
- [x] 2.2 在同组测试中断言池参数绑定：默认值生效、`REDIS_POOL_MAX_ACTIVE` 等环境变量覆盖生效（`DataRedisProperties.Lettuce.Pool` 各字段，含 max-wait Duration）；验证覆盖场景测试通过
- [x] 2.3 优雅停机路径验证：上下文关闭后连接工厂销毁无异常（沿用 `server.shutdown: graceful`，可由上下文测试的 close 断言覆盖）；验证测试通过

## 3. 回归与兼容验证

- [x] 3.1 复跑自有存储既有测试 `RedisSessionStoreTest`、`RedisConversationHistoryStoreTest`，确认键格式、v1/v2 编码、TTL 与降级行为零回归；`mvn -pl echannel-agent-runtime test` 输出留存
- [x] 3.2 在有真实 Redis 的环境执行 `AGENT_TEST_REDIS=1` 可选集成测试（`RedisDistributedStoreIntegrationTest`、`HarnessSnapshotLifecycleIntegrationTest`），确认 Harness Jedis 路径不受影响；无 Redis 环境则记录跳过原因
- [x] 3.3 真实 Redis 环境手工冒烟（2026-12-31 本地 Redis：app:18082 以 `agent.session.store=redis`、`AGENT_HARNESS_MODE=legacy` 启动，两轮 `POST /api/v1/chat` 均 `code=0/COMPLETED`，`GET /conversations/{sid}` turnCount 1→2，日志无 ERROR/连接泄漏；实例已停止）：以 `agent.session.store=redis` 启动 runtime，完成一轮会话写入/读取与历史列表查询，确认存量数据可读、日志无连接泄漏告警；留存操作记录

## Workflow follow-up

- Archive the change after implementation, review, and the verification tasks above are satisfied.
- Verify the archived result with `openspec status`.

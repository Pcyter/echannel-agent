# ADR：Agent 全局限流采用自写 Servlet Filter + 单机令牌桶（零依赖）

| 字段 | 值 |
|---|---|
| 编号 | ADR-20261220-03 |
| 状态 | 已接受 |
| 关联任务 | TASK-20261220-gateway-cleanup-ratelimit |
| 决策人 | Opus |

## 背景

网关 `echannel-agent-gateway`(:8080) 是 Spring Cloud Gateway 的 Servlet WebMVC 变体（非 Reactor），唯一入口，单实例部署（内网演示环境），已有最高优先级 `TraceHeaderFilter`。`/api/agent/**` 背后是 LLM 同步调用（非流式），并发请求既贵又慢，需要全局限流；仓库红线禁止未经人工确认改依赖清单（pom.xml 在 deny 列表），因此"引标准件"不是零成本选项。完整推理见 OpenSpec 变更 `remove-gateway-view-agent-rate-limit` 的 design.md D1–D3。

## 决策

限流用自写 Servlet `RateLimitFilter`（`OncePerRequestFilter`，Order 排在 `TraceHeaderFilter` 之后一级）+ 单机线程安全令牌桶实现，仅拦 `/api/agent/**`（OPTIONS 预检放行），阈值（容量 10 / 每秒补充 5）经 `gateway.rate-limit.*` 配置绑定，超限返回 HTTP 429 + `{code:4290, message:"请求过于频繁，请稍后再试", traceId}` JSON 体。

## 理由

1. 单实例网关下，单机令牌桶语义与"全局 QPS"完全等价，无需跨进程共享计数
2. webmvc 变体对官方 `RequestRateLimiter`/`RedisRateLimiter`（reactive 栈）的兼容性未经验证，赌它属于无谓风险
3. 零新增依赖：不动 pom.xml（仓库红线：依赖变更需人工确认），不引 Redis 运维负担
4. 100 行内的纯逻辑可完全单测（容量、拒绝、恢复、封顶四类场景），替代方案无对应优势

## 被否决的方案

| 方案 | 否决原因 |
|---|---|
| SCG 官方 RequestRateLimiter + RedisRateLimiter | 强制引 Redis 依赖；webmvc 变体兼容性未验证（reactive Lua 路径） |
| Bucket4j + Redis | 引两个依赖解决一个单实例就能解决的问题；运维负担不成比例 |
| Nginx/外部层限流 | 引入本环境没有的基础设施层；演示环境无独立反向代理（网关即出口） |

## 后果

- 正面：零依赖、可单测、阈值可配；traceId 经 MDC 复用既有 TraceHeaderFilter 语义
- 负面 / 风险：网关将来多实例时各实例独立计数，全局阈值变为 N×阈值——届时换 Bucket4j+Redis，规格不变仅实现替换（design.md 风险节已记）
- 需要人工复核的点：429 错误码 4290 与业务码段（1001–1010）无冲突；CORS 预检 OPTIONS 必须放行（否则预检失败会被误判为限流）

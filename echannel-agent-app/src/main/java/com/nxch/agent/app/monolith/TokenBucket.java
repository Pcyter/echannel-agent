package com.nxch.agent.app.monolith;

/**
 * 单机线程安全令牌桶：按耗时补充、容量封顶、取不到立即返回 false（不排队）。
 * 单体进程内即"全局限流"；多实例部署时需换分布式实现。
 *
 * <p>原 echannel-agent-gateway 模块 {@code RateLimitFilter.TokenBucket} 下沉；
 * 网关模块删除后由本类作为全仓唯一持有方。</p>
 */
public final class TokenBucket {

    private final int capacity;
    private final double refillPerSecond;
    private double tokens;
    private long lastRefillNanos;

    public TokenBucket(int capacity, double refillPerSecond) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1, got " + capacity);
        }
        if (refillPerSecond <= 0) {
            throw new IllegalArgumentException("refillPerSecond must be > 0, got " + refillPerSecond);
        }
        this.capacity = capacity;
        this.refillPerSecond = refillPerSecond;
        this.tokens = capacity;
        this.lastRefillNanos = System.nanoTime();
    }

    /** 取一个令牌；不足返回 false。补充量按距上次取用/补充的耗时计算，封顶为容量。 */
    public synchronized boolean tryAcquire() {
        long now = System.nanoTime();
        double refill = (now - lastRefillNanos) / 1_000_000_000.0 * refillPerSecond;
        if (refill > 0) {
            tokens = Math.min(capacity, tokens + refill);
            lastRefillNanos = now;
        }
        if (tokens >= 1) {
            tokens -= 1;
            return true;
        }
        return false;
    }
}

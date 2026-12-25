package com.nxch.agent.gateway.filter;

import com.nxch.agent.gateway.config.GatewayProps;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * TASK-20261220-gateway-cleanup-ratelimit（ADR-20261220-03）：
 * Agent / Graph / Runtime 路由全局限流。仅拦 /api/agent/**、/api/graph/**、
 * /api/runtime/**，单机令牌桶（容量/补充速率经 {@code gateway.rate-limit.*} 配置），
 * 取不到令牌 fail-fast 返回 HTTP 429 + 业务信封 JSON（code=4290）。
 *
 * <p>排序：TraceHeaderFilter（HIGHEST_PRECEDENCE）之后一级——超限响应时
 * 可直接复用 MDC 中的 traceId，保证响应体与 X-Trace-Id 一致。</p>
 *
 * <p>CORS 预检（OPTIONS）放行不消耗令牌，避免预检失败被误判为限流；
 * /api/rdmp/** 与网关自有接口不经过本过滤器逻辑。</p>
 */

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RateLimitFilter extends OncePerRequestFilter {

    static final int REJECTED_STATUS = 429;
    static final int REJECTED_CODE = 4290;
    static final String REJECTED_MESSAGE = "请求过于频繁，请稍后再试";
    private static final java.util.List<String> LIMITED_PREFIXES = java.util.List.of(
            "/api/agent/", "/api/graph/", "/api/runtime/");

    private final GatewayProps props;
    private TokenBucket bucket;

    public RateLimitFilter(GatewayProps props) {
        this.props = props;
    }

    @PostConstruct
    public void initBucket() {
        GatewayProps.RateLimit cfg = props.rateLimit();
        this.bucket = new TokenBucket(cfg.capacity(), cfg.refillPerSecond());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (limited(request) && !bucket.tryAcquire()) {
            writeRejected(request, response);
            return;
        }
        chain.doFilter(request, response);
    }

    /** 仅 Agent / Graph / Runtime 前缀的非预检请求计入限流。 */
    private boolean limited(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return false;
        }
        String uri = request.getRequestURI();
        return LIMITED_PREFIXES.stream().anyMatch(uri::startsWith);
    }

    private void writeRejected(HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        String traceId = MDC.get("traceId");
        response.setStatus(REJECTED_STATUS);
        response.setContentType("application/json;charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        String body = "{\"code\":" + REJECTED_CODE
                + ",\"message\":\"" + REJECTED_MESSAGE
                + "\",\"traceId\":\"" + traceId + "\"}";
        response.getWriter().write(body);
    }

    /**
     * 单机线程安全令牌桶：按耗时补充、容量封顶、取不到立即返回 false（不排队）。
     * 网关单实例部署，进程内即"全局"；多实例时需换分布式实现（见 ADR 后果节）。
     */
    public static final class TokenBucket {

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
}

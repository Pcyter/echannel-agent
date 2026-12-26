package com.nxch.agent.gateway.filter;

import com.nxch.agent.gateway.config.GatewayProps;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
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
 *
 * <p>拒绝日志（ops-observability：限流拒绝逐次留痕 / 每秒闸门）：每次拒绝先打一条
 * {@code WARN gateway.rate-limit.rejected}（规则名、限流键=命中前缀、客户端 IP、方法、路径、
 * 状态码、业务码），保证单次请求可凭 traceId 追溯；同一自然秒内超过
 * {@code gateway.rate-limit.log.max-per-second}（缺省 20，0 表示不限）后只计数，
 * 秒结束后补一条 {@code gateway.rate-limit.rejected.summary suppressed=N count=M}，
 * 避免被刷屏时把磁盘打满。</p>
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RateLimitFilter extends OncePerRequestFilter {

    static final int REJECTED_STATUS = 429;
    static final int REJECTED_CODE = 4290;
    static final String REJECTED_MESSAGE = "请求过于频繁，请稍后再试";
    /** 限流规则名，写入拒绝日志的 rule= 字段（对应 application.yml 的 gateway.rate-limit 一节）。 */
    static final String RULE = "rate-limit";
    private static final java.util.List<String> LIMITED_PREFIXES = java.util.List.of(
            "/api/agent/", "/api/graph/", "/api/runtime/");
    private static final long FLUSH_INTERVAL_SECONDS = 1L;

    private final GatewayProps props;
    private final LongSupplier epochSecond;
    private final boolean summaryFlusher;

    /** 当前统计窗口（epoch 秒）、窗口内累计拒绝数、被闸门抑制的条数。 */
    private final AtomicLong windowSecond = new AtomicLong(Long.MIN_VALUE);
    private final AtomicInteger windowRejected = new AtomicInteger();
    private final AtomicInteger windowSuppressed = new AtomicInteger();

    private TokenBucket bucket;
    private ScheduledExecutorService flusher;

    /**
     * 生产构造器。类里有两个构造器，Spring 无法自动选，故显式标注注入点。
     */
    @Autowired
    public RateLimitFilter(GatewayProps props) {
        this(props, () -> System.currentTimeMillis() / 1000L, true);
    }

    /**
     * 单测入口：注入秒级时钟并关掉汇总线程，保证"同一秒 50 次拒绝"这类断言可重复。
     *
     * @param epochSecond    秒级时钟
     * @param summaryFlusher 是否启用后台汇总线程（生产 true；单测 false，由用例手动调用
     *                       {@link #flushIfWindowRolled()}）
     */
    public RateLimitFilter(GatewayProps props, LongSupplier epochSecond, boolean summaryFlusher) {
        this.props = props;
        this.epochSecond = epochSecond;
        this.summaryFlusher = summaryFlusher;
    }

    @PostConstruct
    public void initBucket() {
        GatewayProps.RateLimit cfg = props.rateLimit();
        this.bucket = new TokenBucket(cfg.capacity(), cfg.refillPerSecond());
        if (summaryFlusher && cfg.logMaxPerSecond() > 0) {
            this.flusher = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "gateway-ratelimit-log-flush");
                thread.setDaemon(true);
                return thread;
            });
            this.flusher.scheduleWithFixedDelay(this::flushIfWindowRolled,
                    FLUSH_INTERVAL_SECONDS, FLUSH_INTERVAL_SECONDS, TimeUnit.SECONDS);
        }
    }

    @PreDestroy
    public void shutdownFlusher() {
        if (flusher != null) {
            flusher.shutdownNow();
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        flushIfWindowRolled();
        String key = limitedKey(request);
        if (key != null && !bucket.tryAcquire()) {
            logRejected(key, request);
            writeRejected(request, response);
            return;
        }
        chain.doFilter(request, response);
    }

    /** 命中的限流前缀（去掉结尾 `/` 作为日志里的限流键）；不归本过滤器管的请求返回 null。 */
    private String limitedKey(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return null;
        }
        String uri = request.getRequestURI();
        for (String prefix : LIMITED_PREFIXES) {
            if (uri.startsWith(prefix)) {
                return prefix.substring(0, prefix.length() - 1);
            }
        }
        return null;
    }

    /**
     * 逐次拒绝日志 + 每秒闸门。
     *
     * <p>超出上限的拒绝只计入 {@code windowSuppressed}，不落行；汇总行在
     * {@link #flushIfWindowRolled()} 里补，避免高频攻击把日志打满。</p>
     */
    private void logRejected(String key, HttpServletRequest request) {
        int maxPerSecond = props.rateLimit().logMaxPerSecond();
        int sequence = windowRejected.incrementAndGet();
        if (maxPerSecond > 0 && sequence > maxPerSecond) {
            windowSuppressed.incrementAndGet();
            return;
        }
        log.warn("gateway.rate-limit.rejected rule={} key={} clientIp={} method={} path={} status={} code={}",
                RULE, key, request.getRemoteAddr(), request.getMethod(), request.getRequestURI(),
                REJECTED_STATUS, REJECTED_CODE);
    }

    /**
     * 窗口滚动：秒变了就把上一秒的计数结账，有抑制则补一条汇总行。
     *
     * <p>每个进入本过滤器的请求都会先调它一次；生产环境另有 1 秒一次的后台线程，
     * 保证"该秒结束后补一条"即使后续没有流量也成立。</p>
     */
    void flushIfWindowRolled() {
        long now = epochSecond.getAsLong();
        if (windowSecond.get() == now) {
            return;
        }
        synchronized (this) {
            if (windowSecond.get() == now) {
                return;
            }
            int suppressed = windowSuppressed.getAndSet(0);
            int rejected = windowRejected.getAndSet(0);
            windowSecond.set(now);
            if (suppressed > 0) {
                log.warn("gateway.rate-limit.rejected.summary suppressed={} count={}", suppressed, rejected);
            }
        }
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

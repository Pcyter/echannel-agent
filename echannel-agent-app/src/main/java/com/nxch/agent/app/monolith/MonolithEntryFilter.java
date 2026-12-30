package com.nxch.agent.app.monolith;

import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.gateway.config.GatewayProps;
import com.nxch.agent.gateway.filter.RateLimitFilter.TokenBucket;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * 模块化单体统一入口过滤链：等价替代原网关的 Trace 头透传、前缀路由（StripPrefix 语义）、
 * 对话类前缀令牌桶限流与路由日志，不发起本地回环 HTTP。
 *
 * <p>映射规则：{@code /api/agent/**}、{@code /api/rdmp/**}、{@code /api/graph/**} 剥两段前缀分发；
 * graph 的协议端点 {@code /a2a}、{@code /.well-known/agent-card.json} 重写到 {@code /graph/**}；
 * {@code /api/runtime/**} 统一重写到 {@code /runtime/**}（协议端点带模块前缀，避免与 graph 冲突）。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class MonolithEntryFilter extends OncePerRequestFilter {

    static final String TRACE_HEADER = "X-Trace-Id";
    static final String USER_HEADER = "X-User-Id";
    static final String TASK_HEADER = "X-Task-Id";
    static final int REJECTED_STATUS = 429;
    static final int REJECTED_CODE = 4290;
    static final String REJECTED_MESSAGE = "请求过于频繁，请稍后再试";
    static final String RULE = "rate-limit";
    private static final String API_PREFIX = "/api/";
    private static final int NOT_FOUND = 404;
    private static final int SERVER_ERROR = 500;
    private static final long FLUSH_INTERVAL_SECONDS = 1L;
    private static final List<String> LIMITED_PREFIXES = List.of(
            "/api/agent", "/api/graph", "/api/runtime");

    private final GatewayProps props;
    private final LongSupplier epochSecond;
    private final boolean summaryFlusher;

    private final AtomicLong windowSecond = new AtomicLong(Long.MIN_VALUE);
    private final AtomicInteger windowRejected = new AtomicInteger();
    private final AtomicInteger windowSuppressed = new AtomicInteger();

    private TokenBucket bucket;
    private ScheduledExecutorService flusher;

    @Autowired
    public MonolithEntryFilter(GatewayProps props) {
        this(props, () -> System.currentTimeMillis() / 1000L, true);
    }

    /** 单测入口：注入秒级时钟并关闭汇总线程，保证“同秒 N 次拒绝”的断言可重复。 */
    MonolithEntryFilter(GatewayProps props, LongSupplier epochSecond, boolean summaryFlusher) {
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
                Thread thread = new Thread(runnable, "monolith-ratelimit-log-flush");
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
        String method = request.getMethod();
        String originalPath = request.getRequestURI();
        boolean preflight = "OPTIONS".equalsIgnoreCase(method);
        String incomingTrace = request.getHeader(TRACE_HEADER);
        String traceId = incomingTrace == null || incomingTrace.isBlank()
                ? UUID.randomUUID().toString() : incomingTrace;
        String taskId = headerOr(request, TASK_HEADER, UUID.randomUUID().toString());
        String userId = headerOr(request, USER_HEADER, "anonymous");
        MDC.put("traceId", traceId);
        TraceContext.set(traceId, taskId, userId);
        response.setHeader(TRACE_HEADER, traceId);
        try {
            if (originalPath == null || !originalPath.startsWith(API_PREFIX) || preflight) {
                chain.doFilter(new HeaderRequestWrapper(request, TRACE_HEADER, traceId), response);
                return;
            }
            flushIfWindowRolled();
            String limitedKey = limitedKey(originalPath);
            if (limitedKey != null && !bucket.tryAcquire()) {
                logRejected(limitedKey, request);
                writeRejected(response, traceId);
                return;
            }
            Route route = resolve(originalPath);
            long startNanos = System.nanoTime();
            Throwable failure = null;
            try {
                HttpServletRequest target = route == null
                        ? new HeaderRequestWrapper(request, TRACE_HEADER, traceId)
                        : new RewriteRequestWrapper(request, route.targetPath(), TRACE_HEADER, traceId);
                chain.doFilter(target, response);
            } catch (Throwable t) {
                failure = t;
                throw t;
            } finally {
                logRoute(route, method, originalPath, response, startNanos, failure, request.isAsyncStarted());
            }
        } finally {
            TraceContext.clear();
            MDC.remove("traceId");
        }
    }

    /** 命中的限流前缀；不归限流管的请求返回 null。 */
    private String limitedKey(String uri) {
        for (String prefix : LIMITED_PREFIXES) {
            if (uri.equals(prefix) || uri.startsWith(prefix + "/")) {
                return prefix;
            }
        }
        return null;
    }

    /**
     * 前缀路由解析；未命中返回 null。
     */
    static Route resolve(String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        if (path.equals("/api/agent") || path.startsWith("/api/agent/")) {
            return new Route("agent", stripPrefix(path, "/api/agent"));
        }
        if (path.equals("/api/rdmp") || path.startsWith("/api/rdmp/")) {
            return new Route("rdmp", stripPrefix(path, "/api/rdmp"));
        }
        if (path.equals("/api/graph") || path.startsWith("/api/graph/")) {
            String rest = stripPrefix(path, "/api/graph");
            if (rest.equals("/a2a") || rest.equals("/.well-known/agent-card.json")) {
                return new Route("graph", "/graph" + rest);
            }
            return new Route("graph", rest);
        }
        if (path.equals("/api/runtime") || path.startsWith("/api/runtime/")) {
            return new Route("runtime", "/runtime" + stripPrefix(path, "/api/runtime"));
        }
        return null;
    }

    private static String stripPrefix(String path, String prefix) {
        String rest = path.substring(prefix.length());
        return rest.isEmpty() ? "/" : rest;
    }

    private void logRoute(Route route, String method, String path, HttpServletResponse response,
                          long startNanos, Throwable failure, boolean asyncStarted) {
        int status = failure != null ? SERVER_ERROR : response.getStatus();
        long costMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        if (route == null) {
            if (status == NOT_FOUND) {
                log.warn("gateway.route.miss method={} path={}", method, path);
            }
            return;
        }
        String upstream = "inprocess://" + route.id();
        if (status >= 500) {
            log.error("gateway.route route={} upstream={} method={} path={} status={} costMs={} stream={}",
                    route.id(), upstream, method, path, status, costMs, asyncStarted);
        } else if (status >= 400) {
            log.warn("gateway.route route={} upstream={} method={} path={} status={} costMs={} stream={}",
                    route.id(), upstream, method, path, status, costMs, asyncStarted);
        } else {
            log.info("gateway.route route={} upstream={} method={} path={} status={} costMs={} stream={}",
                    route.id(), upstream, method, path, status, costMs, asyncStarted);
        }
    }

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

    private void writeRejected(HttpServletResponse response, String traceId) throws IOException {
        response.setStatus(REJECTED_STATUS);
        response.setContentType("application/json;charset=UTF-8");
        response.setCharacterEncoding("UTF-8");
        String body = "{\"code\":" + REJECTED_CODE
                + ",\"message\":\"" + REJECTED_MESSAGE
                + "\",\"traceId\":\"" + traceId + "\"}";
        response.getWriter().write(body);
    }

    private static String headerOr(HttpServletRequest request, String name, String fallback) {
        String value = request.getHeader(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    /** 命中的单体入口路由：id 用于日志与目标标识，targetPath 为进程内重写后的路径。 */
    record Route(String id, String targetPath) {
    }

    /** 注入/覆盖单个请求头，其余原样透传。 */
    private static class HeaderRequestWrapper extends HttpServletRequestWrapper {

        private final String headerName;
        private final String headerValue;

        HeaderRequestWrapper(HttpServletRequest request, String name, String value) {
            super(request);
            this.headerName = name;
            this.headerValue = value;
        }

        @Override
        public String getHeader(String name) {
            if (headerName.equalsIgnoreCase(name)) {
                return headerValue;
            }
            return super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            if (headerName.equalsIgnoreCase(name)) {
                return Collections.enumeration(Collections.singletonList(headerValue));
            }
            return super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            Enumeration<String> names = super.getHeaderNames();
            List<String> list = Collections.list(names);
            if (!list.contains(headerName)) {
                list.add(headerName);
            }
            return Collections.enumeration(list);
        }
    }

    /** 前缀剥离 + 头部注入的请求包装器。 */
    private static final class RewriteRequestWrapper extends HeaderRequestWrapper {

        private final String uri;

        RewriteRequestWrapper(HttpServletRequest request, String uri, String headerName, String headerValue) {
            super(request, headerName, headerValue);
            this.uri = uri;
        }

        @Override
        public String getRequestURI() {
            return uri;
        }

        @Override
        public String getServletPath() {
            return uri;
        }
    }
}

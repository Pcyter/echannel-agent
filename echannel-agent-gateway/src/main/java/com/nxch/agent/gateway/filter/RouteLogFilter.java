package com.nxch.agent.gateway.filter;

import com.nxch.agent.gateway.support.GatewayRouteResolver;
import com.nxch.agent.gateway.support.GatewayRouteResolver.RouteMatch;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 路由转发日志（ops-observability：路由转发逐请求留痕 / 路由未命中须留痕）。
 *
 * <p>每个 {@code /api/**} 非预检请求在处理结束后留下<b>一条</b>记录：
 * 2xx/3xx 走 {@code INFO}，4xx 走 {@code WARN}，5xx 走 {@code ERROR}；未匹配任何路由且响应为 404 时
 * 改打 {@code WARN gateway.route.miss}，不产生 {@code gateway.route}。</p>
 *
 * <p>排序在 {@link RateLimitFilter}（{@code HIGHEST_PRECEDENCE + 1}）之后一级：被限流拒绝的请求
 * 在上一层就返回，进不到这里，因此天然满足"被拒请求不产生转发日志"。</p>
 *
 * <p>日志参数只传标量（字符串/整数/布尔），不传实体与集合，避免 {@code toString()} 抛异常影响业务
 * （日志是旁路，失败不得改变响应）。{@code traceId} 由 logback pattern 的 {@code [%X{traceId}]} 输出，
 * 消息内不重复。</p>
 *
 * <p>流式/异步请求（SSE）在 {@code chain} 返回时只代表"已建立上游响应"，
 * {@code costMs} 是首段耗时而非流全程；此时 {@code stream=true} 明确标注，
 * 不要把它当成流结束的证据。若 {@code chain} 抛异常，容器随后才写 500，
 * 本条日志可能仍记 200——异常本身有堆栈，排障以堆栈为准。</p>
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class RouteLogFilter extends OncePerRequestFilter {

    static final String API_PREFIX = "/api/";
    private static final int NOT_FOUND = 404;

    private final GatewayRouteResolver routeResolver;

    public RouteLogFilter(GatewayRouteResolver routeResolver) {
        this.routeResolver = routeResolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (!logged(request)) {
            chain.doFilter(request, response);
            return;
        }
        long startNanos = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            logRoute(request, response, startNanos);
        }
    }

    /** 只记网关转发的业务请求：`/api/**` 且非 CORS 预检。运维接口、静态资源不记。 */
    private boolean logged(HttpServletRequest request) {
        return !"OPTIONS".equalsIgnoreCase(request.getMethod())
                && request.getRequestURI() != null
                && request.getRequestURI().startsWith(API_PREFIX);
    }

    private void logRoute(HttpServletRequest request, HttpServletResponse response, long startNanos) {
        String method = request.getMethod();
        String path = request.getRequestURI();
        int status = response.getStatus();
        long costMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);

        RouteMatch match = routeResolver.resolve(path);
        if (match == null) {
            if (status == NOT_FOUND) {
                log.warn("gateway.route.miss method={} path={}", method, path);
            }
            return;
        }

        if (status >= 500) {
            log.error("gateway.route route={} upstream={} method={} path={} status={} costMs={} stream={}",
                    match.routeId(), match.upstream(), method, path, status, costMs, request.isAsyncStarted());
        } else if (status >= 400) {
            log.warn("gateway.route route={} upstream={} method={} path={} status={} costMs={} stream={}",
                    match.routeId(), match.upstream(), method, path, status, costMs, request.isAsyncStarted());
        } else {
            log.info("gateway.route route={} upstream={} method={} path={} status={} costMs={} stream={}",
                    match.routeId(), match.upstream(), method, path, status, costMs, request.isAsyncStarted());
        }
    }
}

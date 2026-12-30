package com.nxch.agent.runtime.config;

import com.nxch.agent.common.trace.TraceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * 链路上下文过滤器：生成或透传 traceId，写入响应头，并清理 ThreadLocal。
 *
 * <p>单体统一入口 {@code MonolithEntryFilter} 已先行建立 TraceContext；本过滤器保留为
 * 库内兜底（直连模块路径的测试/复用场景），在单体中重复执行时以入口已有值为准。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String TRACE_HEADER = "X-Trace-Id";
    public static final String TASK_HEADER = "X-Task-Id";
    public static final String USER_HEADER = "X-User-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String traceId = headerOr(request, TRACE_HEADER, UUID.randomUUID().toString());
        String taskId = headerOr(request, TASK_HEADER, UUID.randomUUID().toString());
        String userId = headerOr(request, USER_HEADER, "anonymous");

        TraceContext.set(traceId, taskId, userId);
        response.setHeader(TRACE_HEADER, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            TraceContext.clear();
        }
    }

    private static String headerOr(HttpServletRequest request, String name, String fallback) {
        String value = request.getHeader(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}

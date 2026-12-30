package com.nxch.agent.gateway.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * G05：X-Trace-Id / X-User-Id 透传到下游。
 *
 * <p>进入网关时若无 X-Trace-Id 则生成，写入 MDC、回写响应头，并通过请求包装器
 * 注入到下游请求，使 traceId 从前端贯通到 rdmp/app。X-User-Id 原样透传
 * （沿用 V1.2 软约束，网关不做鉴权）。</p>
 */
@Component
@ConditionalOnProperty(name = "agent.gateway.standalone", havingValue = "true", matchIfMissing = true)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceHeaderFilter extends OncePerRequestFilter {

    public static final String TRACE_HEADER = "X-Trace-Id";
    public static final String USER_HEADER = "X-User-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String traceId = request.getHeader(TRACE_HEADER);
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().replace("-", "");
        }
        MDC.put("traceId", traceId);
        response.setHeader(TRACE_HEADER, traceId);
        try {
            chain.doFilter(new TraceRequestWrapper(request, TRACE_HEADER, traceId), response);
        } finally {
            MDC.remove("traceId");
        }
    }

    /** 注入/覆盖单个请求头，其余原样透传。 */
    private static class TraceRequestWrapper extends HttpServletRequestWrapper {
        private final String headerName;
        private final String headerValue;

        TraceRequestWrapper(HttpServletRequest request, String name, String value) {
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
}

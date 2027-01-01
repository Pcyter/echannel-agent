package com.nxch.agent.rdmp.auth;

import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.rdmp.config.AuthProperties;
import com.nxch.agent.rdmp.service.AuthService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** 认证过滤器：解析 Bearer Token 或内部服务凭证，拒绝匿名访问受保护接口。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class AuthFilter extends OncePerRequestFilter {

    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    public static final String USER_HEADER = "X-User-Id";

    private final AuthService authService;
    private final AuthProperties properties;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String method = request.getMethod();
        String path = request.getRequestURI();
        if ("OPTIONS".equalsIgnoreCase(method) || isWhitelisted(method, path)) {
            filterChain.doFilter(request, response);
            return;
        }
        boolean logout = "POST".equalsIgnoreCase(method) && "/api/v1/auth/logout".equals(path);
        AuthContext.Principal principal = authService.authenticateBearer(bearer(request), logout);
        if (principal == null && validInternalToken(request.getHeader(INTERNAL_TOKEN_HEADER))) {
            String userId = request.getHeader(USER_HEADER);
            if (userId == null || userId.isBlank()) {
                userId = "anonymous";
            }
            principal = new AuthContext.Principal(null, null, userId.trim(), "INTERNAL", false, true);
        }
        if (principal == null) {
            writeUnauthorized(response);
            return;
        }
        AuthContext.set(principal);
        try {
            filterChain.doFilter(request, response);
        } finally {
            AuthContext.clear();
        }
    }

    private static boolean isWhitelisted(String method, String path) {
        if ("POST".equalsIgnoreCase(method) && "/api/v1/auth/login".equals(path)) {
            return true;
        }
        if ("GET".equalsIgnoreCase(method)
                && ("/actuator/health".equals(path) || "/actuator/info".equals(path))) {
            return true;
        }
        return "/error".equals(path);
    }

    private static String bearer(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        String token = header.substring(7).trim();
        return token.isEmpty() ? null : token;
    }

    private boolean validInternalToken(String supplied) {
        String expected = properties.getInternalToken();
        if (expected.isEmpty() || supplied == null || supplied.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeUnauthorized(HttpServletResponse response) throws IOException {
        String traceId = TraceContext.traceIdOr("-").replace("\\", "\\\\").replace("\"", "\\\"");
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":1013,\"message\":\"请先登录\",\"data\":null,\"traceId\":\""
                + traceId + "\"}");
    }
}

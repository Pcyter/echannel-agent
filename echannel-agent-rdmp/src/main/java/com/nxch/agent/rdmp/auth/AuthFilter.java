package com.nxch.agent.rdmp.auth;

import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.rdmp.config.AuthProperties;
import com.nxch.agent.rdmp.service.AuthService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** 认证过滤器：解析 Bearer Token 或内部服务凭证，拒绝匿名访问受保护接口。 */
@Slf4j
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
        String bearerToken = bearer(request);
        AuthContext.Principal principal = authService.authenticateBearer(bearerToken, logout);
        if (principal == null && validInternalToken(request.getHeader(INTERNAL_TOKEN_HEADER))) {
            String userId = request.getHeader(USER_HEADER);
            if (userId == null || userId.isBlank()) {
                userId = "anonymous";
            }
            principal = new AuthContext.Principal(null, null, userId.trim(), "INTERNAL", false, true);
        }
        if (principal == null) {
            log.warn("auth.reject path={} traceId={} reason={}", path, TraceContext.traceIdOr("-"),
                    rejectReason(request, bearerToken));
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

    /** 认证失败原因：只描述类别与配置状态，绝不拼接任何 Token/凭证原值。 */
    private String rejectReason(HttpServletRequest request, String bearerToken) {
        boolean hasBearer = bearerToken != null;
        String internalHeader = request.getHeader(INTERNAL_TOKEN_HEADER);
        boolean hasInternal = internalHeader != null && !internalHeader.isBlank();
        boolean internalEnabled = !properties.getInternalToken().isEmpty();

        StringBuilder reason = new StringBuilder();
        if (hasBearer) {
            reason.append("Bearer 会话无效、已过期或已撤销");
        }
        if (hasInternal) {
            if (reason.length() > 0) {
                reason.append("；");
            }
            reason.append(internalEnabled ? "内部服务凭证不匹配" : "内部服务凭证未启用（RDMP_INTERNAL_TOKEN 为空）");
        }
        if (reason.length() == 0) {
            reason.append("未携带认证凭证");
        }
        return reason.toString();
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

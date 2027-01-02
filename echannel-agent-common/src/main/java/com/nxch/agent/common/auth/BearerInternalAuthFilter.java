package com.nxch.agent.common.auth;

import com.nxch.agent.common.trace.TraceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 「Bearer 或内部 token 二选一」过滤器骨架（4b.1）。
 * 子类提供 {@link TokenVerifier} 与内部 token 常量，并可覆写白名单与 401 渲染；
 * 行为基准来自 rdmp 既有 {@code AuthFilter}（错误码 1013、日志口径零变化）。
 */
@Slf4j
public abstract class BearerInternalAuthFilter extends OncePerRequestFilter {

    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    public static final String USER_HEADER = "X-User-Id";

    /** Bearer 会话校验器（rdmp=本地，app=经 rdmp REST）。 */
    protected final TokenVerifier tokenVerifier;

    protected BearerInternalAuthFilter(TokenVerifier tokenVerifier) {
        this.tokenVerifier = tokenVerifier;
    }

    /** 内部服务凭证常量；空值表示内部通道未启用。 */
    protected abstract String internalToken();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String method = request.getMethod();
        String path = request.getRequestURI();
        if ("OPTIONS".equalsIgnoreCase(method) || isWhitelisted(method, path)) {
            filterChain.doFilter(request, response);
            return;
        }
        boolean logout = "POST".equalsIgnoreCase(method) && logoutPath().equals(path);
        String bearerToken = bearer(request);
        AuthContext.Principal principal = tokenVerifier.verifyBearer(bearerToken, logout);
        if (principal == null && validInternalToken(request.getHeader(INTERNAL_TOKEN_HEADER))) {
            String userId = request.getHeader(USER_HEADER);
            principal = tokenVerifier.internalPrincipal(userId);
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

    /** 登出路径（实现返回 null 表示该服务无登出语义）。 */
    protected String logoutPath() {
        return "/api/v1/auth/logout";
    }

    /** 白名单：默认放行 OPTIONS、登录、健康检查与 /error；子类可扩展。 */
    protected boolean isWhitelisted(String method, String path) {
        if ("POST".equalsIgnoreCase(method) && "/api/v1/auth/login".equals(path)) {
            return true;
        }
        if ("GET".equalsIgnoreCase(method)
                && ("/actuator/health".equals(path) || "/actuator/info".equals(path))) {
            return true;
        }
        return "/error".equals(path);
    }

    protected static String bearer(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        String token = header.substring(7).trim();
        return token.isEmpty() ? null : token;
    }

    /** 认证失败原因：只描述类别与配置状态，绝不拼接任何 Token/凭证原值。 */
    protected String rejectReason(HttpServletRequest request, String bearerToken) {
        boolean hasBearer = bearerToken != null;
        String internalHeader = request.getHeader(INTERNAL_TOKEN_HEADER);
        boolean hasInternal = internalHeader != null && !internalHeader.isBlank();
        boolean internalEnabled = !internalToken().isEmpty();

        StringBuilder reason = new StringBuilder();
        if (hasBearer) {
            reason.append("Bearer 会话无效、已过期或已撤销");
        }
        if (hasInternal) {
            if (reason.length() > 0) {
                reason.append("；");
            }
            reason.append(internalEnabled ? "内部服务凭证不匹配" : "内部服务凭证未启用");
        }
        if (reason.length() == 0) {
            reason.append("未携带认证凭证");
        }
        return reason.toString();
    }

    protected boolean validInternalToken(String supplied) {
        String expected = internalToken();
        if (expected.isEmpty() || supplied == null || supplied.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8));
    }

    /** 401 渲染：统一信封 + 1013 错误码（与 rdmp 既有口径逐字一致）。 */
    protected void writeUnauthorized(HttpServletResponse response) throws IOException {
        String traceId = TraceContext.traceIdOr("-").replace("\\", "\\\\").replace("\"", "\\\"");
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":1013,\"message\":\"请先登录\",\"data\":null,\"traceId\":\""
                + traceId + "\"}");
    }
}

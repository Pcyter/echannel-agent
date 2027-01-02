package com.nxch.agent.common.auth;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Set;

/**
 * 强制改密门禁与 {@link RequireRole} 等值校验（自 rdmp 下沉，4b.1）。
 * 拒绝统一抛 {@link AuthDeniedException}（1013 未登录 / 1015 强制改密 / 1016 无权限），
 * 由各服务全局异常处理器渲染既有信封，错误码零变化。
 */
public class RoleGateInterceptor implements HandlerInterceptor {

    /** 强制改密期间仍可访问的路径。 */
    public static final Set<String> CHANGE_PASSWORD_ALLOWED = Set.of(
            "/api/v1/auth/me", "/api/v1/auth/logout", "/api/v1/auth/change-password");

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("POST".equalsIgnoreCase(request.getMethod())
                && "/api/v1/auth/login".equals(request.getRequestURI())) {
            return true;
        }
        AuthContext.Principal principal = AuthContext.get();
        if (principal == null) {
            throw new AuthDeniedException(1013, "请先登录");
        }
        if (principal.mustChangePassword() && !CHANGE_PASSWORD_ALLOWED.contains(request.getRequestURI())) {
            throw new AuthDeniedException(1015, "请先修改初始密码");
        }
        RequireRole annotation = null;
        if (handler instanceof HandlerMethod method) {
            annotation = method.getMethodAnnotation(RequireRole.class);
            if (annotation == null) {
                annotation = method.getBeanType().getAnnotation(RequireRole.class);
            }
        }
        if (annotation != null && !annotation.value().equals(principal.role())) {
            throw new AuthDeniedException(1016, "无权限访问该资源");
        }
        return true;
    }
}

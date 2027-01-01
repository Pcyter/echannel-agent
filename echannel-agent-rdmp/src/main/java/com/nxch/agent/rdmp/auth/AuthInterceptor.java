package com.nxch.agent.rdmp.auth;

import com.nxch.agent.rdmp.service.BizException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Set;

/** 强制改密与角色权限校验（配合 AuthFilter 使用）。 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private static final Set<String> CHANGE_PASSWORD_ALLOWED = Set.of(
            "/api/v1/auth/me", "/api/v1/auth/logout", "/api/v1/auth/change-password");

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if ("POST".equalsIgnoreCase(request.getMethod()) && "/api/v1/auth/login".equals(request.getRequestURI())) {
            return true;
        }
        AuthContext.Principal principal = AuthContext.get();
        if (principal == null) {
            throw new BizException(1013, "请先登录");
        }
        if (principal.mustChangePassword() && !CHANGE_PASSWORD_ALLOWED.contains(request.getRequestURI())) {
            throw new BizException(1015, "请先修改初始密码");
        }
        RequireRole annotation = null;
        if (handler instanceof HandlerMethod method) {
            annotation = method.getMethodAnnotation(RequireRole.class);
            if (annotation == null) {
                annotation = method.getBeanType().getAnnotation(RequireRole.class);
            }
        }
        if (annotation != null && !annotation.value().equals(principal.role())) {
            throw new BizException(1016, "无权限访问该资源");
        }
        return true;
    }
}

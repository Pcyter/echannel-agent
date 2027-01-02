package com.nxch.agent.app.auth;

import com.nxch.agent.common.auth.BearerInternalAuthFilter;
import com.nxch.agent.common.auth.TokenVerifier;
import com.nxch.agent.runtime.config.RdmpProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * app 侧认证过滤器（4b.3）：仅对全局技能管理员接口 {@code /api/v1/admin/skills/**}
 * 强制 Bearer（或内部 token 维护通道）；对话全链路维持 {@code X-User-Id} 软约束不变。
 * 内部凭证与 rdmp 共用 {@code RDMP_INTERNAL_TOKEN}，通道 Principal.role=INTERNAL。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AdminSkillsAuthFilter extends BearerInternalAuthFilter {

    private final RdmpProperties properties;

    public AdminSkillsAuthFilter(TokenVerifier tokenVerifier, RdmpProperties properties) {
        super(tokenVerifier);
        this.properties = properties;
    }

    /** 非管理员路径一律放行（保持既有对话软约束口径）；admin/skills 与 admin/models 走完整校验。 */
    @Override
    protected boolean isWhitelisted(String method, String path) {
        if (!isProtectedAdminPath(path)) {
            return true;
        }
        return super.isWhitelisted(method, path);
    }

    /** 该服务无登出语义：admin 路径不解释 logout。 */
    @Override
    protected String logoutPath() {
        return "/__none__";
    }

    @Override
    protected String internalToken() {
        return properties.getInternalToken();
    }

    @Override
    protected void writeUnauthorized(HttpServletResponse response) throws IOException {
        // 与 rdmp 401 信封一致（1013），前端统一触发重新登录
        super.writeUnauthorized(response);
    }

    static boolean isProtectedAdminPath(String path) {
        return path != null && ((path.equals("/api/v1/admin/skills") || path.startsWith("/api/v1/admin/skills/"))
                || (path.equals("/api/v1/admin/models") || path.startsWith("/api/v1/admin/models/")));
    }

    static boolean isAdminSkillsPath(String path) {
        return isProtectedAdminPath(path);
    }

    static boolean isAdminSkillsPath(HttpServletRequest request) {
        return isAdminSkillsPath(request.getRequestURI());
    }
}

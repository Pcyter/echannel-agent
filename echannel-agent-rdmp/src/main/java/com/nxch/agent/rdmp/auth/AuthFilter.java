package com.nxch.agent.rdmp.auth;

import com.nxch.agent.common.auth.BearerInternalAuthFilter;
import com.nxch.agent.rdmp.config.AuthProperties;
import com.nxch.agent.rdmp.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 认证过滤器：解析 Bearer Token 或内部服务凭证，拒绝匿名访问受保护接口。
 * 4b.1 起骨架下沉 common（{@link BearerInternalAuthFilter}），本类只保留 rdmp 侧差异：
 * 本地会话校验、内部 token 配置键与拒绝原因描述——错误码 1013 与日志口径零变化。
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AuthFilter extends BearerInternalAuthFilter {

    private final AuthService authService;
    private final AuthProperties properties;

    public AuthFilter(AuthService authService, AuthProperties properties) {
        // 方法引用直连 authenticateBearer：本地校验语义不变，测试替身 stub 同一方法即可生效
        super(authService::authenticateBearer);
        this.authService = authService;
        this.properties = properties;
    }

    @Override
    protected String internalToken() {
        return properties.getInternalToken();
    }

    @Override
    protected String rejectReason(HttpServletRequest request, String bearerToken) {
        String reason = super.rejectReason(request, bearerToken);
        // 保留既有措辞：内部通道未启用时点名具体配置键（不泄露凭证值）
        String internalHeader = request.getHeader(INTERNAL_TOKEN_HEADER);
        if (internalHeader != null && !internalHeader.isBlank() && internalToken().isEmpty()
                && reason.contains("内部服务凭证未启用")) {
            return reason.replace("内部服务凭证未启用", "内部服务凭证未启用（RDMP_INTERNAL_TOKEN 为空）");
        }
        return reason;
    }

    @Override
    protected void writeUnauthorized(HttpServletResponse response) throws IOException {
        // 与下沉前逐字一致：1013 + traceId 信封（common 默认实现同格式，这里显式覆写保持审计锚点）
        super.writeUnauthorized(response);
    }
}

package com.nxch.agent.common.auth;

/**
 * Token 校验抽象（4b.1）：rdmp 注入本地会话校验实现；app 等服务注入经 rdmp REST
 * （{@code GET /api/v1/auth/me}）的远程实现（带短 TTL 缓存，失败/超时默认拒绝）。
 * 实现不得把 Token 原值写入日志（A6 红线 6）。
 */
public interface TokenVerifier {

    /**
     * 校验 Bearer 会话；有效返回 Principal（含 role），无效/过期返回 null。
     *
     * @param token  Bearer 凭证（可能为 null）
     * @param logout 本次是否为登出请求（决定是否放行已撤销会话的登出语义，由实现解释）
     */
    AuthContext.Principal verifyBearer(String token, boolean logout);

    /** 内部服务通道的 Principal（role=INTERNAL、trustedInternal=true）；调用方先校验内部 token 常量等值。 */
    default AuthContext.Principal internalPrincipal(String userId) {
        String name = userId == null || userId.isBlank() ? "anonymous" : userId.trim();
        return new AuthContext.Principal(null, null, name, "INTERNAL", false, true);
    }
}

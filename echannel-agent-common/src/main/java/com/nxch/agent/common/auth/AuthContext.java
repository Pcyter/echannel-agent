package com.nxch.agent.common.auth;

import com.nxch.agent.common.trace.TraceContext;

/** 当前请求认证上下文；由认证过滤器建立并在请求结束时清理（自 rdmp 下沉，4b.1）。 */
public final class AuthContext {

    private static final ThreadLocal<Principal> HOLDER = new ThreadLocal<>();

    private AuthContext() {
    }

    public record Principal(
            Long userId,
            Long sessionId,
            String username,
            String role,
            boolean mustChangePassword,
            boolean trustedInternal) {
    }

    public static void set(Principal principal) {
        HOLDER.set(principal);
        if (principal != null) {
            TraceContext.set(TraceContext.traceIdOr("-"), null, principal.username());
        }
    }

    public static Principal get() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }

    /** 业务操作人：认证账号优先；仅受信内部通道允许使用 X-User-Id。 */
    public static String operator() {
        Principal principal = HOLDER.get();
        if (principal == null) {
            return "anonymous";
        }
        return principal.username() == null || principal.username().isBlank()
                ? "anonymous" : principal.username();
    }
}

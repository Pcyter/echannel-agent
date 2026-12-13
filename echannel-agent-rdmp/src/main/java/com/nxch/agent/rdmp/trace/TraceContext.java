package com.nxch.agent.rdmp.trace;

import org.slf4j.MDC;

/**
 * 链路上下文（rdmp 自持同构实现，与 app/core 的 TraceContext 无代码共享）。
 * 语义：traceId 链路追踪、userId 操作人（无鉴权内网软约束，可伪造已在文档声明）。
 */
public final class TraceContext {

    private static final ThreadLocal<String> TRACE_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> USER_ID = new ThreadLocal<>();

    private TraceContext() {
    }

    public static void set(String traceId, String userId) {
        TRACE_ID.set(traceId);
        USER_ID.set(userId);
        MDC.put("traceId", traceId);
    }

    public static String traceId() {
        return TRACE_ID.get();
    }

    public static String traceIdOr(String fallback) {
        String v = TRACE_ID.get();
        return v == null || v.isBlank() ? fallback : v;
    }

    public static String userIdOr(String fallback) {
        String v = USER_ID.get();
        return v == null || v.isBlank() ? fallback : v;
    }

    public static void clear() {
        TRACE_ID.remove();
        USER_ID.remove();
        MDC.remove("traceId");
    }
}

package com.nxch.agent.core.guard;

import java.util.Optional;

/**
 * 轻量链路上下文。由接入层在请求入口设置，守门与审计读取。
 * 用 ThreadLocal 而不是 MDC，避免与日志框架耦合。
 */
public final class TraceContext {

    private static final ThreadLocal<String> TRACE_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> TASK_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> USER_ID = new ThreadLocal<>();

    private TraceContext() {
    }

    public static void set(String traceId, String taskId, String userId) {
        TRACE_ID.set(traceId);
        TASK_ID.set(taskId);
        USER_ID.set(userId);
    }

    public static Optional<String> traceId() {
        return Optional.ofNullable(TRACE_ID.get());
    }

    public static Optional<String> taskId() {
        return Optional.ofNullable(TASK_ID.get());
    }

    public static Optional<String> userId() {
        return Optional.ofNullable(USER_ID.get());
    }

    public static void clear() {
        TRACE_ID.remove();
        TASK_ID.remove();
        USER_ID.remove();
    }

    public static String traceIdOr(String fallback) {
        return traceId().orElse(fallback);
    }

    public static String taskIdOr(String fallback) {
        return taskId().orElse(fallback);
    }

    public static String userIdOr(String fallback) {
        return userId().orElse(fallback);
    }
}

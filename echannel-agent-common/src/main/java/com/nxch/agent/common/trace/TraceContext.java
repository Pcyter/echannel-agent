package com.nxch.agent.common.trace;

import org.slf4j.MDC;

import java.util.Optional;

/**
 * 全项目唯一的链路上下文：ThreadLocal 承载 traceId/taskId/userId，同时把 traceId 写入 MDC。
 *
 * <p>为什么两套都用：日志格式是 {@code [%X{traceId}]}，MDC 不写则所有服务的日志占位符输出空白；
 * 而 taskId/userId 只在进程内传递，用 ThreadLocal 就够了。接入层必须在请求入口 {@link #set}、
 * 在 finally 里 {@link #clear}，否则线程复用会串号。</p>
 */
public final class TraceContext {

    private static final String MDC_TRACE_ID = "traceId";

    private static final ThreadLocal<String> TRACE_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> TASK_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> USER_ID = new ThreadLocal<>();

    private TraceContext() {
    }

    /**
     * 写入本轮链路上下文；traceId 为空时清掉 MDC，避免残留上一轮的 id。
     *
     * @param traceId 链路标识，缺失时由调用方决定是否生成
     * @param taskId  任务标识，可空
     * @param userId  操作人，可空
     */
    public static void set(String traceId, String taskId, String userId) {
        TRACE_ID.set(traceId);
        TASK_ID.set(taskId);
        USER_ID.set(userId);
        if (traceId == null || traceId.isBlank()) {
            MDC.remove(MDC_TRACE_ID);
        } else {
            MDC.put(MDC_TRACE_ID, traceId);
        }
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

    public static String traceIdOr(String fallback) {
        return traceId().orElse(fallback);
    }

    public static String taskIdOr(String fallback) {
        return taskId().orElse(fallback);
    }

    public static String userIdOr(String fallback) {
        return userId().orElse(fallback);
    }

    public static void clear() {
        TRACE_ID.remove();
        TASK_ID.remove();
        USER_ID.remove();
        MDC.remove(MDC_TRACE_ID);
    }
}

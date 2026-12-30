package com.nxch.agent.app.monolith;

import com.nxch.agent.common.trace.TraceContext;

import java.util.function.Supplier;

/**
 * 进程内服务调用链路上下文：以调用方提供的身份与追踪号临时覆盖当前线程的
 * {@link TraceContext}，调用结束（含异常）后恢复原值，避免跨模块调用互相污染。
 */
final class InProcessContext {

    private InProcessContext() {
    }

    static <T> T call(String userId, String traceId, String taskId, Supplier<T> action) {
        String prevTrace = TraceContext.traceId().orElse(null);
        String prevTask = TraceContext.taskId().orElse(null);
        String prevUser = TraceContext.userId().orElse(null);
        String nextTrace = traceId == null || traceId.isBlank()
                ? (prevTrace == null ? "-" : prevTrace) : traceId;
        String nextTask = taskId == null ? prevTask : taskId;
        String nextUser = userId == null || userId.isBlank() ? prevUser : userId;
        TraceContext.set(nextTrace, nextTask, nextUser);
        try {
            return action.get();
        } finally {
            if (prevTrace == null && prevTask == null && prevUser == null) {
                TraceContext.clear();
            } else {
                TraceContext.set(prevTrace, prevTask, prevUser);
            }
        }
    }
}

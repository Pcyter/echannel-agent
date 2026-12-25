package com.nxch.agent.graph.controller;

import com.nxch.agent.core.guard.TraceContext;

/**
 * 统一响应体：{@code {code, message, data, traceId}}，与 rdmp / app 模块同形。
 *
 * <p>code 口径：0 成功；1011-1019 留给流程视图的只读查询（1011 结构图、1012 轨迹）。
 * traceId 优先取请求头透传值，缺省回落链路上下文，再缺省记 "-"。</p>
 */
public record ApiResponse<T>(int code, String message, T data, String traceId) {

    public static <T> ApiResponse<T> ok(T data, String traceId) {
        return new ApiResponse<>(0, "ok", data, traceIdOrFallback(traceId));
    }

    public static <T> ApiResponse<T> fail(int code, String message, String traceId) {
        return new ApiResponse<>(code, message, null, traceIdOrFallback(traceId));
    }

    private static String traceIdOrFallback(String traceId) {
        if (traceId != null && !traceId.isBlank()) {
            return traceId;
        }
        return TraceContext.traceIdOr("-");
    }
}

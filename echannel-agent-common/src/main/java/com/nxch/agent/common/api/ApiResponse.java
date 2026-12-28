package com.nxch.agent.common.api;

import com.nxch.agent.common.trace.TraceContext;

/**
 * 全项目唯一的统一响应体：{@code {code, message, data, traceId}}。
 *
 * <p>code 口径：{@code 0} 成功；{@code 1001–1010} 业务错误；{@code 1011/1012} 流程视图只读查询。
 * 码值语义归各能力规格，本类只负责信封形状与 traceId 取值。</p>
 *
 * <p>重载取三处历史实现的并集：{@link #ok(Object)} 与 {@link #fail(int, String)} 为默认形态，
 * {@link #ok(Object, String)} 支持"请求头优先"的显式 traceId，{@link #ok()} 用于无数据成功。</p>
 */
public record ApiResponse<T>(int code, String message, T data, String traceId) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "ok", data, TraceContext.traceIdOr("-"));
    }

    public static <T> ApiResponse<T> ok() {
        return ok(null);
    }

    public static <T> ApiResponse<T> ok(T data, String traceId) {
        return new ApiResponse<>(0, "ok", data, traceIdOrFallback(traceId));
    }

    public static <T> ApiResponse<T> fail(int code, String message) {
        return new ApiResponse<>(code, message, null, TraceContext.traceIdOr("-"));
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

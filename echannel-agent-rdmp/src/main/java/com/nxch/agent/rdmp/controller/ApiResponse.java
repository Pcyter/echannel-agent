package com.nxch.agent.rdmp.controller;

import com.nxch.agent.rdmp.trace.TraceContext;

/**
 * 统一响应体（技术设计 §4）：{code, message, data, traceId}。
 * code 口径：0 成功；1001-1010 业务错误码（BE-02+ 启用）。
 */
public record ApiResponse<T>(int code, String message, T data, String traceId) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "ok", data, TraceContext.traceIdOr("-"));
    }

    public static <T> ApiResponse<T> ok() {
        return ok(null);
    }

    public static <T> ApiResponse<T> fail(int code, String message) {
        return new ApiResponse<>(code, message, null, TraceContext.traceIdOr("-"));
    }
}

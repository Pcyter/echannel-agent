package com.nxch.agent.app.controller;

import com.nxch.agent.core.guard.TraceContext;

public record ApiResponse<T>(int code, String message, T data, String traceId) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "ok", data, TraceContext.traceIdOr("-"));
    }

    public static <T> ApiResponse<T> fail(int code, String message) {
        return new ApiResponse<>(code, message, null, TraceContext.traceIdOr("-"));
    }
}

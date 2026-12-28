package com.nxch.agent.core.a2a;

/**
 * A2A 传输或协议协商异常。对上层只暴露可读中文，不泄露内部异常类名。
 */
public class A2aTransportException extends RuntimeException {

    /** 失败原因分类：超时 / 不可达 / 不可用。 */
    public enum Kind {
        TIMEOUT,
        UNREACHABLE,
        UNAVAILABLE
    }

    private final Kind kind;
    private final int statusCode;

    public A2aTransportException(String message) {
        this(message, Kind.UNAVAILABLE, 0);
    }

    public A2aTransportException(String message, Kind kind) {
        this(message, kind, 0);
    }

    public A2aTransportException(String message, Kind kind, int statusCode) {
        super(message);
        this.kind = kind == null ? Kind.UNAVAILABLE : kind;
        this.statusCode = statusCode;
    }

    public Kind kind() {
        return kind;
    }

    /** 对端返回的 HTTP 状态码；无状态码时为 0。 */
    public int statusCode() {
        return statusCode;
    }
}

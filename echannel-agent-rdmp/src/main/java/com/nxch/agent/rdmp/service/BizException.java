package com.nxch.agent.rdmp.service;

/**
 * 业务异常：code 取技术设计 §4.3 的 1001-1010；由 GlobalExceptionHandler 统一转响应体。
 */
public class BizException extends RuntimeException {

    private final int code;

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}

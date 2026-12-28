package com.nxch.agent.core.model;

/**
 * 出网拦截异常。由守门装饰器抛出，调用方必须降级而不是重试。
 */
public class ModelAccessDeniedException extends RuntimeException {

    public ModelAccessDeniedException(String message) {
        super(message);
    }
}

package com.nxch.agent.common.auth;

import lombok.Getter;

/**
 * 认证/授权拒绝（4b.1）：携带与既有错误码口径一致的 code（1013 未登录 / 1015 强制改密 /
 * 1016 无权限），由各服务全局异常处理器渲染为统一信封，行为与下沉前逐字一致。
 */
@Getter
public class AuthDeniedException extends RuntimeException {

    private final int code;

    public AuthDeniedException(int code, String message) {
        super(message);
        this.code = code;
    }
}

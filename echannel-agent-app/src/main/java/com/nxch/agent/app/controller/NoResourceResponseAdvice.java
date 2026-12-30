package com.nxch.agent.app.controller;

import com.nxch.agent.common.api.ApiResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 未匹配任何接口或静态资源时的全局 404 响应。
 *
 * <p>单体聚合多个模块后，各模块异常处理器按包范围隔离；未命中处理器时仍由本类统一返回
 * 与既有 app 语义一致的 404 信封 {@code code=404}，避免回落到无 code 字段的默认错误页。</p>
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class NoResourceResponseAdvice {

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(404, "接口不存在或已下线。"));
    }
}

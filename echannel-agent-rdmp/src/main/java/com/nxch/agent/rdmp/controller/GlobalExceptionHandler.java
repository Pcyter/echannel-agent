package com.nxch.agent.rdmp.controller;

import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.trace.TraceContext;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * 全局异常 → 统一响应体。错误码口径见技术设计 §4.3：1006 参数校验失败。
 *
 * <p>日志口径（add-comments-and-logging）：业务异常与参数非法打 WARN，带 code/path/operator，供运维判断
 * "是谁在什么路径上被哪条规则拦下"；未预期异常打 ERROR 并带堆栈。响应体始终不暴露异常类型、SQL 或内网地址。</p>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException e,
                                                              HttpServletRequest request) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .collect(Collectors.joining("; "));
        log.warn("request.invalid code=1006 method={} path={} operator={} detail={}",
                request.getMethod(), request.getRequestURI(),
                TraceContext.userIdOr("anonymous"), message);
        return ResponseEntity.badRequest().body(ApiResponse.fail(1006, message));
    }

    /** 业务异常（ADR-20261213-03）：1001→404，其余业务码→400；响应体 code 保持业务码。 */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBiz(BizException e, HttpServletRequest request) {
        HttpStatus status = e.getCode() == 1001 ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST;
        log.warn("request.rejected code={} method={} path={} operator={} reason={}",
                e.getCode(), request.getMethod(), request.getRequestURI(),
                TraceContext.userIdOr("anonymous"), e.getMessage());
        return ResponseEntity.status(status).body(ApiResponse.fail(e.getCode(), e.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleBadRequest(IllegalArgumentException e,
                                                              HttpServletRequest request) {
        log.warn("request.invalid code=1006 method={} path={} operator={} detail={}",
                request.getMethod(), request.getRequestURI(),
                TraceContext.userIdOr("anonymous"), e.getMessage());
        return ResponseEntity.badRequest().body(ApiResponse.fail(1006, e.getMessage()));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.fail(1001, "资源不存在"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception e, HttpServletRequest request) {
        log.error("request.failed code=500 method={} path={} operator={} error={}",
                request.getMethod(), request.getRequestURI(),
                TraceContext.userIdOr("anonymous"), e.getClass().getSimpleName(), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.fail(500, "服务内部错误: " + e.getClass().getSimpleName()));
    }
}

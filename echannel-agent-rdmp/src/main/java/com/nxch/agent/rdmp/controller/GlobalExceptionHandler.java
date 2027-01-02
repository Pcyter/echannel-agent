package com.nxch.agent.rdmp.controller;

import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.common.auth.AuthDeniedException;
import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.service.ConflictBizException;
import com.nxch.agent.common.trace.TraceContext;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * 全局异常 → 统一响应体。错误码口径见技术设计 §4.3：1006 参数校验失败。
 *
 * <p>日志口径（add-comments-and-logging）：业务异常与参数非法打 WARN，带 code/path/operator，供运维判断
 * "是谁在什么路径上被哪条规则拦下"；未预期异常打 ERROR 并带堆栈。响应体始终不暴露异常类型、SQL 或内网地址。</p>
 */
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    /** 未预期异常的统一文案：与 app 模块 {@code GlobalExceptionHandler} 逐字一致，禁回传异常类名（P4-3）。 */
    static final String UNEXPECTED_MESSAGE = "服务暂时不可用，请稍后重试。";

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

    /** 业务异常（ADR-20261213-03 + add-rdmp-user-auth）：按业务码映射 HTTP 状态，响应体 code 保持业务码。 */
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBiz(BizException e, HttpServletRequest request) {
        HttpStatus status = statusFor(e);
        log.warn("request.rejected code={} method={} path={} operator={} reason={}",
                e.getCode(), request.getMethod(), request.getRequestURI(),
                TraceContext.userIdOr("anonymous"), e.getMessage());
        return ResponseEntity.status(status).body(ApiResponse.fail(e.getCode(), e.getMessage()));
    }

    /** 认证拒绝（4b.1 组件下沉后 common 拦截器抛出）：与 BizException 同码同信封，HTTP 状态映射一致。 */
    @ExceptionHandler(AuthDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleAuthDenied(AuthDeniedException e, HttpServletRequest request) {
        HttpStatus status = switch (e.getCode()) {
            case 1011, 1012, 1013 -> HttpStatus.UNAUTHORIZED;
            case 1015, 1016 -> HttpStatus.FORBIDDEN;
            default -> HttpStatus.BAD_REQUEST;
        };
        log.warn("request.rejected code={} method={} path={} operator={} reason={}",
                e.getCode(), request.getMethod(), request.getRequestURI(),
                TraceContext.userIdOr("anonymous"), e.getMessage());
        return ResponseEntity.status(status).body(ApiResponse.fail(e.getCode(), e.getMessage()));
    }

    private static HttpStatus statusFor(BizException e) {
        if (e instanceof ConflictBizException) {
            return HttpStatus.CONFLICT;
        }
        return switch (e.getCode()) {
            case 1001 -> HttpStatus.NOT_FOUND;
            case 1011, 1012, 1013 -> HttpStatus.UNAUTHORIZED;
            case 1015, 1016 -> HttpStatus.FORBIDDEN;
            case 1017 -> HttpStatus.CONFLICT;
            default -> HttpStatus.BAD_REQUEST;
        };
    }

    /** 参数类型不匹配（B-06）：400 + 统一信封，消除 500/HTML 双态与异常解析器英文报错。 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException e,
                                                                HttpServletRequest request) {
        String field = e.getName() == null ? "请求参数" : e.getName();
        String message = "参数格式不正确：" + field + " 应为合法值";
        log.warn("request.invalid code=1006 method={} path={} operator={} detail={}",
                request.getMethod(), request.getRequestURI(),
                TraceContext.userIdOr("anonymous"), message);
        return ResponseEntity.badRequest().body(ApiResponse.fail(1006, message));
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
        // 异常类型只出现在堆栈里（末位 Throwable 参数），不拼进日志占位符、更不进响应体（P4-3）
        log.error("request.failed code=500 method={} path={} operator={}",
                request.getMethod(), request.getRequestURI(),
                TraceContext.userIdOr("anonymous"), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.fail(500, UNEXPECTED_MESSAGE));
    }
}

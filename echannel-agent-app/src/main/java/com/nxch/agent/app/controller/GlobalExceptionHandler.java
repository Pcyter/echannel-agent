package com.nxch.agent.app.controller;

import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.runtime.dialogue.UserFacingText;
import com.nxch.agent.core.conversation.ConversationNotFoundException;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * 统一异常出口。响应文案面向使用者：说明发生了什么与可以怎么做，技术细节只写日志；
 * 追踪号由 {@link ApiResponse#traceId()} 提供，便于用户报障时对齐日志。
 */
@RestControllerAdvice(basePackages = "com.nxch.agent.app")
@Slf4j
public class GlobalExceptionHandler {

    /** 请求字段 -> 用户可读名称。 */
    private static final Map<String, String> FIELD_LABELS = Map.of(
            "sessionId", "会话标识",
            "input", "问题内容",
            "maxRounds", "最大思考轮次",
            "allowedTools", "已授权的操作");

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(err -> label(err.getField()) + err.getDefaultMessage())
                .collect(Collectors.joining("；"));
        return ResponseEntity.badRequest().body(ApiResponse.fail(400, "请求还需要调整：" + message));
    }

    @ExceptionHandler(ToolNotAllowedException.class)
    public ResponseEntity<ApiResponse<Void>> handleToolDenied(ToolNotAllowedException e) {
        log.warn("工具调用被拒绝 traceId={} reason={} detail={}",
                TraceContext.traceIdOr("-"), e.getReason(), e.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.fail(403, UserFacingText.reason("ToolNotAllowed", null)));
    }

    @ExceptionHandler(ConversationNotFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleConversationNotFound(ConversationNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(404, e.getMessage()));
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ApiResponse<Void>> handleHistoryUnavailable(DataAccessException e) {
        log.warn("历史对话存储不可用 traceId={}", TraceContext.traceIdOr("-"), e);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.fail(503, "历史对话暂时无法加载，你的对话不受影响；可以稍后重试或新建会话。"));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleBadRequest(IllegalArgumentException e) {
        log.warn("请求参数非法 traceId={} detail={}", TraceContext.traceIdOr("-"), e.getMessage());
        return ResponseEntity.badRequest().body(ApiResponse.fail(400, "请求还需要调整，请检查后重试。"));
    }

    /** 未匹配到任何接口或静态资源：明确返回 404，不再落到兜底 500。 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(NoResourceFoundException e) {
        log.warn("请求的接口不存在 traceId={} path={}", TraceContext.traceIdOr("-"), e.getResourcePath());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(404, "接口不存在或已下线。"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception e) {
        log.error("未预期异常 traceId={}", TraceContext.traceIdOr("-"), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.fail(500, "服务暂时不可用，请稍后重试。"));
    }

    private static String label(String field) {
        return FIELD_LABELS.getOrDefault(field, field) + "：";
    }
}

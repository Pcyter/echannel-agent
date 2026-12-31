package com.nxch.agent.app.controller;

import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.common.trace.TraceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 活动轮控制入口：运行中插话与显式停止。
 *
 * <p>只负责取调用方身份（{@code X-User-Id}，由过滤器写入 {@link TraceContext}）并转交
 * {@link ChatTurnOrchestrator}；不直接接触 SSE 连接。跨用户时按
 * {@code userId|sessionId|taskId} 找不到活动轮，返回可接受的无活动轮结果而非异常。</p>
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ChatTurnControlController {

    private final ChatTurnOrchestrator orchestrator;

    public record InterjectRequest(String sessionId, String taskId, String input) {
    }

    public record CancelRequest(String sessionId, String taskId, String reason) {
    }

    @PostMapping("/chat/turns/interject")
    public ApiResponse<Map<String, Object>> interject(@RequestBody InterjectRequest request) {
        String userId = TraceContext.userId().orElse("anonymous");
        ChatTurnOrchestrator.InterjectionOutcome outcome = orchestrator.interject(
                userId, request.sessionId(), request.taskId(), request.input());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accepted", outcome.accepted());
        data.put("seq", outcome.seq());
        data.put("status", outcome.status());
        if (outcome.message() != null) {
            data.put("message", outcome.message());
        }
        return ApiResponse.ok(data);
    }

    @PostMapping("/chat/turns/cancel")
    public ApiResponse<Map<String, Object>> cancel(@RequestBody CancelRequest request) {
        String userId = TraceContext.userId().orElse("anonymous");
        ChatTurnOrchestrator.CancelOutcome outcome = orchestrator.cancelActiveTurn(
                userId, request.sessionId(), request.taskId(),
                request.reason() == null || request.reason().isBlank() ? "USER_STOPPED" : request.reason());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("cancelled", outcome.cancelled());
        data.put("reason", outcome.reason());
        return ApiResponse.ok(data);
    }
}

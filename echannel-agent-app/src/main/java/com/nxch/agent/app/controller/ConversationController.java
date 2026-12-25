package com.nxch.agent.app.controller;

import com.nxch.agent.core.conversation.AssistantSnapshot;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationNotFoundException;
import com.nxch.agent.core.conversation.ConversationPage;
import com.nxch.agent.core.conversation.ConversationSummary;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.Clarification;
import com.nxch.agent.core.runtime.Evidence;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 对话历史接口：列表、详情、重命名、删除。所有查询以请求方用户标识隔离，
 * 响应只暴露用户可理解的字段，不回传对话槽位等内部结构。
 */
@RestController
@RequestMapping("/api/v1")
public class ConversationController {

    private final ConversationHistoryStore history;

    public ConversationController(ConversationHistoryStore history) {
        this.history = history;
    }

    @GetMapping("/conversations")
    public ApiResponse<ConversationPageView> list(
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) Long before) {
        ConversationPage page = history.page(userId(), limit, before);
        List<ConversationSummaryView> items = page.items().stream()
                .map(ConversationSummaryView::from)
                .toList();
        return ApiResponse.ok(new ConversationPageView(items, page.available(), page.nextBefore()));
    }

    @GetMapping("/conversations/{sessionId}")
    public ApiResponse<ConversationDetailView> detail(@PathVariable String sessionId) {
        String userId = userId();
        ConversationSummary summary = history.summary(userId, sessionId)
                .orElseThrow(ConversationNotFoundException::new);
        List<ConversationTurnView> turns = history.load(userId, sessionId).stream()
                .map(turn -> new ConversationTurnView(turn.ts(), turn.user(),
                        AssistantView.from(turn.assistant())))
                .toList();
        return ApiResponse.ok(new ConversationDetailView(summary.sessionId(), summary.title(),
                summary.createdAt(), summary.updatedAt(), summary.turnCount(), turns));
    }

    @PatchMapping("/conversations/{sessionId}")
    public ResponseEntity<ApiResponse<ConversationSummaryView>> rename(
            @PathVariable String sessionId,
            @RequestBody(required = false) RenameConversationRequest request) {
        String title = request == null ? null : request.title();
        try {
            ConversationSummary summary = history.rename(userId(), sessionId, title);
            return ResponseEntity.ok(ApiResponse.ok(ConversationSummaryView.from(summary)));
        } catch (ConversationNotFoundException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(
                    ApiResponse.fail(400, e.getMessage() == null ? "标题不能为空" : e.getMessage()));
        }
    }

    @DeleteMapping("/conversations/{sessionId}")
    public ApiResponse<Map<String, Boolean>> delete(@PathVariable String sessionId) {
        history.delete(userId(), sessionId);
        return ApiResponse.ok(Map.of("deleted", true));
    }

    private static String userId() {
        return TraceContext.userId().orElse("anonymous");
    }

    public record RenameConversationRequest(String title) {
    }

    public record ConversationSummaryView(String sessionId, String title, long createdAt,
                                          long updatedAt, int turnCount, String lastSnippet) {
        static ConversationSummaryView from(ConversationSummary summary) {
            return new ConversationSummaryView(summary.sessionId(), summary.title(),
                    summary.createdAt(), summary.updatedAt(), summary.turnCount(), summary.lastSnippet());
        }
    }

    public record ConversationPageView(List<ConversationSummaryView> items, boolean available,
                                       Long nextBefore) {
    }

    public record ConversationTurnView(long ts, String user, AssistantView assistant) {
    }

    public record AssistantView(String text, String status, String confidence, List<String> steps,
                                List<Evidence> evidence, List<Action> actions,
                                Clarification clarification, boolean degraded, String degradeReason) {
        static AssistantView from(AssistantSnapshot snapshot) {
            return new AssistantView(snapshot.text(), snapshot.status().name(),
                    snapshot.confidence().name(), snapshot.steps(), snapshot.evidence(),
                    snapshot.actions(), snapshot.clarification(), snapshot.degraded(),
                    snapshot.degradeReason());
        }
    }

    public record ConversationDetailView(String sessionId, String title, long createdAt,
                                         long updatedAt, int turnCount, List<ConversationTurnView> turns) {
    }
}

package com.nxch.agent.app.dto;

import com.nxch.agent.core.conversation.AssistantSnapshot;
import com.nxch.agent.core.conversation.ConversationSummary;
import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.Clarification;
import com.nxch.agent.core.runtime.Evidence;

import java.util.List;

/**
 * 对话历史接口的前后端交互类型（原内嵌于 ConversationController，本次归位到 dto 包）。
 */
public final class ConversationDtos {

    private ConversationDtos() {
    }

    public record RenameConversationRequest(String title) {
    }

    public record ConversationSummaryView(String sessionId, String title, long createdAt,
                                          long updatedAt, int turnCount, String lastSnippet) {

        public static ConversationSummaryView from(ConversationSummary summary) {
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

        public static AssistantView from(AssistantSnapshot snapshot) {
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

package com.nxch.agent.core.conversation;

import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.TurnStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConversationModelTest {

    @Test
    void titleTrimsBlankEdges() {
        assertThat(ConversationTitles.normalize("  渠道酬金对账  ")).isEqualTo("渠道酬金对账");
    }

    @Test
    void blankTitleIsRejected() {
        assertThatThrownBy(() -> ConversationTitles.normalize("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("标题不能为空");
        assertThatThrownBy(() -> ConversationTitles.normalize(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("标题不能为空");
    }

    @Test
    void overlongTitleIsRejectedByCodePoint() {
        String fifty = "字".repeat(50);
        assertThat(ConversationTitles.normalize(fifty)).hasSize(50);

        assertThatThrownBy(() -> ConversationTitles.normalize("字".repeat(51)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("标题最多 50 个字");

        // 25 个表情符号按码点仍在上限内，不应按 UTF-16 长度误判
        String emoji = "🙂".repeat(25);
        assertThat(ConversationTitles.normalize(emoji)).isEqualTo(emoji);
    }

    @Test
    void snapshotFillsMissingFieldsWithDefaults() {
        AssistantSnapshot snapshot = new AssistantSnapshot(null, null, null, null, null, null, null, false, null);

        assertThat(snapshot.text()).isEmpty();
        assertThat(snapshot.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(snapshot.confidence()).isEqualTo(Confidence.MEDIUM);
        assertThat(snapshot.steps()).isEmpty();
        assertThat(snapshot.evidence()).isEmpty();
        assertThat(snapshot.actions()).isEmpty();
    }

    @Test
    void turnKeepsUserTextAndSnapshot() {
        ConversationTurn turn = new ConversationTurn(1000L, "帮我查最近的需求",
                new AssistantSnapshot("结论：共 2 条", TurnStatus.COMPLETED, Confidence.MEDIUM,
                        List.of("理解你的需求"), List.of(), List.of(), null, false, null),
                "{\"tool\":\"rdmp_requirement_query\"}");

        assertThat(turn.user()).isEqualTo("帮我查最近的需求");
        assertThat(turn.assistant().steps()).containsExactly("理解你的需求");
        assertThat(turn.slots()).contains("rdmp_requirement_query");
    }

    @Test
    void nullTurnFieldsAreNormalized() {
        ConversationTurn turn = new ConversationTurn(1L, null, null, null);

        assertThat(turn.user()).isEmpty();
        assertThat(turn.assistant().text()).isEmpty();
        assertThat(turn.assistant().status()).isEqualTo(TurnStatus.COMPLETED);
    }
}

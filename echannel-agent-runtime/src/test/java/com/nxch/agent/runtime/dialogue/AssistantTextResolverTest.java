package com.nxch.agent.runtime.dialogue;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.ToolUseBlock;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AssistantTextResolverTest {

    private Msg assistant(String text) {
        return Msg.builderForRole(MsgRole.ASSISTANT).textContent(text).build();
    }

    @Test
    void plainTextAnswerFromMockChannelIsKeptVerbatim() {
        List<Msg> messages = List.of(
                Msg.builderForRole(MsgRole.USER).textContent("你能做什么？").build(),
                assistant("我可以帮你建需求、查需求进度。"));

        assertThat(AssistantTextResolver.lastAssistantText(messages))
                .contains("我可以帮你建需求、查需求进度。");
    }

    @Test
    void blankTextIsTreatedAsNoAnswer() {
        List<Msg> messages = List.of(assistant("   "));

        assertThat(AssistantTextResolver.lastAssistantText(messages)).isEmpty();
    }

    @Test
    void toolOnlyReplyHasNoAnswer() {
        Msg toolOnly = Msg.builderForRole(MsgRole.ASSISTANT)
                .content(List.of(new ToolUseBlock("call-1", "rdmp_requirement_create", Map.of())))
                .build();

        assertThat(AssistantTextResolver.lastAssistantText(List.of(toolOnly))).isEmpty();
    }

    @Test
    void latestAssistantTextWins() {
        List<Msg> messages = List.of(assistant("第一句"), assistant("第二句"));

        assertThat(AssistantTextResolver.lastAssistantText(messages)).contains("第二句");
    }

    @Test
    void emptyOrNullHistoryYieldsNoAnswer() {
        assertThat(AssistantTextResolver.lastAssistantText(List.of())).isEmpty();
        assertThat(AssistantTextResolver.lastAssistantText(null)).isEmpty();
    }
}

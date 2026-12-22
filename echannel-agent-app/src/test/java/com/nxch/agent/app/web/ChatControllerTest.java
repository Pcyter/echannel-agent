package com.nxch.agent.app.web;

import com.nxch.agent.app.config.AgentProperties;
import com.nxch.agent.app.rdmp.DialogueExchange;
import com.nxch.agent.app.rdmp.DialogueSlots;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

class ChatControllerTest {

    @Test
    void writesSlotSnapshotBackToSessionAfterRuntimeUpdatesExchange() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        SessionStore sessionStore = Mockito.mock(SessionStore.class);
        Mockito.when(sessionStore.load("s1")).thenReturn(Optional.empty());
        Mockito.doAnswer(invocation -> {
            AgentRequest request = invocation.getArgument(0);
            DialogueExchange exchange = (DialogueExchange) request.variables().get(DialogueExchange.VARIABLE_KEY);
            exchange.updateSlots(exchange.slots()
                    .withTool("rdmp_project_create")
                    .withField("name", "测试项目", DialogueSlots.SOURCE_USER));
            return new AgentReply("t1", "已记录名称", List.of(), Confidence.LOW, List.of(),
                    Usage.unavailable(), false, null);
        }).when(runtime).invoke(any(AgentRequest.class), any(ToolContext.class));

        ChatController controller = new ChatController(runtime, sessionStore, new AgentProperties());
        ApiResponse<ChatResponse> response = controller.chat(
                new ChatRequest("s1", "创建一个项目，名称为：测试项目", List.of(), 8));

        assertThat(response.code()).isZero();
        ArgumentCaptor<SessionData> saved = ArgumentCaptor.forClass(SessionData.class);
        Mockito.verify(sessionStore).save(saved.capture());
        DialogueSlots slots = DialogueSlots.fromJson(saved.getValue().attributes().get(DialogueSlots.SESSION_ATTRIBUTE));
        assertThat(slots.tool()).isEqualTo("rdmp_project_create");
        assertThat(slots.value("name")).isEqualTo("测试项目");
        assertThat(saved.getValue().messages()).extracting(m -> m.role()).containsExactly("user", "assistant");
        Mockito.verify(runtime, Mockito.times(1)).invoke(any(AgentRequest.class), any(ToolContext.class));
    }
}

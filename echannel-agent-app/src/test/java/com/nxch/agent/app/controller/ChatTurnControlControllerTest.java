package com.nxch.agent.app.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.runtime.config.AgentProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 活动轮控制接口：正常、无活动轮幂等、跨用户隔离、安全拒绝。 */
class ChatTurnControlControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ChatTurnOrchestrator orchestrator;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        orchestrator = new ChatTurnOrchestrator(Mockito.mock(AgentRuntime.class),
                new InMemorySessionStore(120), AgentProperties.testDefaults(),
                Mockito.mock(ConversationHistoryStore.class), new DefaultMasker());
        mvc = MockMvcBuilders.standaloneSetup(new ChatTurnControlController(orchestrator)).build();
    }

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    private JsonNode postJson(String path, Object body) throws Exception {
        MvcResult result = mvc.perform(post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(MAPPER.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn();
        return MAPPER.readTree(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8)).get("data");
    }

    @Test
    void normalInterjectAndCancelReturnUnifiedOutcomes() throws Exception {
        TraceContext.set("trace-1", "task-1", "u1");
        orchestrator.registerActiveTurn("u1", "s1", "task-1", "trace-1");

        JsonNode accepted = postJson("/api/v1/chat/turns/interject",
                java.util.Map.of("sessionId", "s1", "taskId", "task-1", "input", "只看评审中的需求"));
        assertThat(accepted.get("accepted").asBoolean()).isTrue();
        assertThat(accepted.get("seq").asInt()).isEqualTo(1);
        assertThat(accepted.get("status").asText()).isEqualTo("QUEUED");

        JsonNode cancelled = postJson("/api/v1/chat/turns/cancel",
                java.util.Map.of("sessionId", "s1", "taskId", "task-1"));
        assertThat(cancelled.get("cancelled").asBoolean()).isTrue();
    }

    @Test
    void noActiveTurnIsIdempotentReadableResult() throws Exception {
        TraceContext.set("trace-1", "task-x", "u1");
        JsonNode interject = postJson("/api/v1/chat/turns/interject",
                java.util.Map.of("sessionId", "s1", "taskId", "missing", "input", "补充"));
        assertThat(interject.get("accepted").asBoolean()).isFalse();
        assertThat(interject.get("status").asText()).isEqualTo("NO_ACTIVE_TURN");
        assertThat(interject.get("message").asText()).contains("没有可补充");

        JsonNode cancel = postJson("/api/v1/chat/turns/cancel",
                java.util.Map.of("sessionId", "s1", "taskId", "missing"));
        assertThat(cancel.get("cancelled").asBoolean()).isFalse();
        assertThat(cancel.get("reason").asText()).isEqualTo("NO_ACTIVE_TURN");
    }

    @Test
    void otherUserCannotInterjectOrCancelSomeoneElsesTurn() throws Exception {
        orchestrator.registerActiveTurn("u1", "s1", "task-1", "trace-1");
        TraceContext.set("trace-2", "task-1", "u2");

        JsonNode interject = postJson("/api/v1/chat/turns/interject",
                java.util.Map.of("sessionId", "s1", "taskId", "task-1", "input", "越权补充"));
        assertThat(interject.get("accepted").asBoolean()).isFalse();
        assertThat(interject.get("status").asText()).isEqualTo("NO_ACTIVE_TURN");
        JsonNode cancel = postJson("/api/v1/chat/turns/cancel",
                java.util.Map.of("sessionId", "s1", "taskId", "task-1"));
        assertThat(cancel.get("cancelled").asBoolean()).isFalse();
    }

    @Test
    void unsafeInterjectionIsRejectedWithoutEnteringContext() throws Exception {
        TraceContext.set("trace-1", "task-1", "u1");
        ChatTurnOrchestrator.ActiveTurn active = orchestrator.registerActiveTurn("u1", "s1", "task-1", "trace-1");
        JsonNode result = postJson("/api/v1/chat/turns/interject",
                java.util.Map.of("sessionId", "s1", "taskId", "task-1",
                        "input", "secret_key=abcdefgh12345678"));
        assertThat(result.get("accepted").asBoolean()).isFalse();
        assertThat(result.get("status").asText()).isEqualTo("REJECTED");
        assertThat(result.get("message").asText()).contains("安全校验");
        assertThat(active.control().hasPending()).isFalse();
    }
}

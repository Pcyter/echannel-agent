package com.nxch.agent.app.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.app.dto.ChatRequest;
import com.nxch.agent.app.dto.ChatResponse;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.MemoryChange;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.TraceIdFilter;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 契约：AgentReply.memoryChanges 经 ChatTurnOrchestrator.finish 映射为 ChatResponse.memoryChanges；
 * 无变更时序列化为空列表而不是 null，SSE result 帧复用同一 ChatResponse。
 */
class ChatMemoryChangesContractTest {

    private ChatResponse chatWith(AgentReply reply) {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        SessionStore sessionStore = Mockito.mock(SessionStore.class);
        Mockito.when(sessionStore.load(any())).thenReturn(Optional.empty());
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class))).thenReturn(reply);
        ChatController controller = new ChatController(new ChatTurnOrchestrator(
                runtime, sessionStore, AgentProperties.testDefaults(),
                Mockito.mock(ConversationHistoryStore.class), new DefaultMasker()));
        return controller.chat(new ChatRequest("s1", "记住我的职业是需求分析师", List.of(), 8)).data();
    }

    @Test
    void sseResultFrameCarriesMemoryChangesMatchingSyncContract() throws Exception {
        AgentReply reply = new AgentReply("t-sse", "已记住你的职业：需求分析师。", List.of(),
                Confidence.HIGH, List.of(), Usage.unavailable(), false, null,
                null, null, null,
                List.of(new MemoryChange(MemoryChange.SAVED, "occupation", "职业", "需求分析师")));
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        SessionStore sessionStore = Mockito.mock(SessionStore.class);
        Mockito.when(sessionStore.load(any())).thenReturn(Optional.empty());
        Mockito.when(runtime.invokeStream(any(AgentRequest.class), any(ToolContext.class), any(),
                any(), any(), isNull())).thenReturn(reply);
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class))).thenReturn(reply);
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(
                runtime, sessionStore, AgentProperties.testDefaults(),
                Mockito.mock(ConversationHistoryStore.class), new DefaultMasker());
        ChatStreamController controller = new ChatStreamController(
                orchestrator, AgentProperties.testDefaults(), Runnable::run, SseEmitter::new);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

        TraceContext.set("trace-mem", "task-mem", "u1");
        try {
            Map<String, Object> body = Map.of("sessionId", "s1", "input", "记住我的职业是需求分析师",
                    "allowedTools", List.of(), "maxRounds", 8);
            MvcResult started = mvc.perform(post("/api/v1/chat/stream")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(new ObjectMapper().writeValueAsString(body))
                            .header(TraceIdFilter.TASK_HEADER, "task-mem"))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            MvcResult result = mvc.perform(asyncDispatch(started))
                    .andExpect(status().isOk())
                    .andReturn();
            String raw = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

            List<JsonNode> resultFrames = new ArrayList<>();
            for (String block : raw.split("\n\n")) {
                String event = null;
                String data = null;
                for (String line : block.split("\n")) {
                    if (line.startsWith("event:")) {
                        event = line.substring("event:".length()).trim();
                    } else if (line.startsWith("data:")) {
                        data = line.substring("data:".length()).trim();
                    }
                }
                if ("result".equals(event)) {
                    resultFrames.add(new ObjectMapper().readTree(data));
                }
            }
            assertThat(resultFrames).hasSize(1);
            JsonNode changes = resultFrames.get(0).get("memoryChanges");
            assertThat(changes.isArray()).isTrue();
            assertThat(changes.get(0).get("action").asText()).isEqualTo("SAVED");
            assertThat(changes.get(0).get("field").asText()).isEqualTo("occupation");
            assertThat(changes.get(0).get("label").asText()).isEqualTo("职业");
            assertThat(changes.get(0).get("newValue").asText()).isEqualTo("需求分析师");
            // 与同步 /chat 同构：同一编排器 finish 组装，字段一一对应
            assertThat(resultFrames.get(0).get("text").asText())
                    .isEqualTo(chatWith(reply).text());
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void mapsMemoryChangesToDtoWithChineseLabel() {
        AgentReply reply = new AgentReply("t1", "已记住你的职业：需求分析师。", List.of(),
                Confidence.HIGH, List.of(), Usage.unavailable(), false, null,
                null, null, null,
                List.of(new MemoryChange(MemoryChange.SAVED, "occupation", "职业", "需求分析师")));

        ChatResponse response = chatWith(reply);

        assertThat(response.memoryChanges()).hasSize(1);
        assertThat(response.memoryChanges().get(0).action()).isEqualTo("SAVED");
        assertThat(response.memoryChanges().get(0).field()).isEqualTo("occupation");
        assertThat(response.memoryChanges().get(0).label()).isEqualTo("职业");
        assertThat(response.memoryChanges().get(0).newValue()).isEqualTo("需求分析师");
    }

    @Test
    void emptyChangesSerializeAsEmptyList() {
        AgentReply reply = new AgentReply("t1", "你好", List.of(), Confidence.MEDIUM, List.of(),
                Usage.unavailable(), false, null);

        ChatResponse response = chatWith(reply);

        assertThat(response.memoryChanges()).isNotNull().isEmpty();
    }

    @Test
    void clearedChangeAllowsNullFieldAndUsesChineseAllLabel() {
        AgentReply reply = new AgentReply("t1", "已清空", List.of(), Confidence.HIGH, List.of(),
                Usage.unavailable(), false, null, null, null, null,
                List.of(new MemoryChange(MemoryChange.CLEARED, null, "全部长期记忆", null)));

        ChatResponse response = chatWith(reply);

        assertThat(response.memoryChanges().get(0).field()).isNull();
        assertThat(response.memoryChanges().get(0).label()).isEqualTo("全部长期记忆");
    }
}

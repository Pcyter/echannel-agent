package com.nxch.agent.app.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.app.dto.ChatRequest;
import com.nxch.agent.app.dto.ChatResponse;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.TraceIdFilter;
import com.nxch.agent.runtime.dialogue.AgentScopeDialogueRuntime;
import com.nxch.agent.runtime.rdmp.RdmpClient;
import com.nxch.agent.runtime.dto.RdmpDtos;
import com.nxch.agent.runtime.rdmp.RequirementApproveTool;
import com.nxch.agent.runtime.rdmp.RequirementCreateTool;
import com.nxch.agent.runtime.rdmp.RequirementQueryTool;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelMessage;
import com.nxch.agent.core.model.ModelOptions;
import com.nxch.agent.core.model.ModelResponse;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** SSE 契约测试：普通问答 / 工具执行 / 澄清 / 未授权 / 降级 / 幂等回放，result 与 /chat 同构。 */
class ChatStreamControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private record Frame(String event, JsonNode data) {
    }

    private static RdmpClient queryClient() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(1L, 1, 20, List.of(new RdmpDtos.RequirementView(
                        8L, "REQ-20261223-0001", "登录失败重试", null, "FEATURE", "P2", "DRAFT",
                        "alice", "anonymous", null, null, null, 1, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0)))));
        return client;
    }

    private static AgentRuntime runtime(ModelGateway gateway) {
        RdmpClient client = queryClient();
        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client), new RequirementApproveTool(client)));
        return new AgentScopeDialogueRuntime(gateway, registry,
                new InMemorySessionStore(120), AgentProperties.testDefaults());
    }

    private static MockMvc mvc(AgentRuntime runtime, ChatTurnOrchestrator holder[]) {
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(runtime,
                new InMemorySessionStore(120), AgentProperties.testDefaults(),
                Mockito.mock(ConversationHistoryStore.class), new DefaultMasker());
        holder[0] = orchestrator;
        ChatStreamController controller = new ChatStreamController(
                orchestrator, AgentProperties.testDefaults(), Runnable::run, SseEmitter::new);
        ChatController sync = new ChatController(orchestrator);
        return MockMvcBuilders.standaloneSetup(controller, sync).build();
    }

    private static List<Frame> frames(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<Frame> frames = new ArrayList<>();
        for (String block : body.split("\n\n")) {
            String event = null;
            String data = null;
            for (String line : block.split("\n")) {
                if (line.startsWith("event:")) {
                    event = line.substring("event:".length()).trim();
                } else if (line.startsWith("data:")) {
                    data = line.substring("data:".length()).trim();
                }
            }
            if (event != null && data != null) {
                try {
                    frames.add(new Frame(event, MAPPER.readTree(data)));
                } catch (Exception e) {
                    throw new IllegalStateException("非法 SSE data: " + data, e);
                }
            }
        }
        return frames;
    }

    private static MvcResult stream(MockMvc mvc, String input, List<String> allowed, String taskId) throws Exception {
        Map<String, Object> body = Map.of("sessionId", "s1", "input", input,
                "allowedTools", allowed, "maxRounds", 8);
        var request = post("/api/v1/chat/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .content(MAPPER.writeValueAsString(body));
        if (taskId != null) {
            request.header(TraceIdFilter.TASK_HEADER, taskId);
        }
        TraceContext.set("trace-1", taskId == null ? "task-default" : taskId, "u1");
        MvcResult started = mvc.perform(request)
                .andExpect(request().asyncStarted())
                .andReturn();
        return mvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andReturn();
    }

    @Test
    void plainAnswerSendsThinkingThenResultMatchingSyncContract() throws Exception {
        ModelGateway gateway = (messages, options) ->
                ModelResponse.ok("{\"tool\":null,\"answer\":\"我可以帮你查需求、建需求。\"}", 10, 8, "mock");
        ChatTurnOrchestrator[] holder = new ChatTurnOrchestrator[1];
        MockMvc mvc = mvc(runtime(gateway), holder);

        TraceContext.set("trace-1", "task-plain", "u1");
        try {
            List<Frame> frames = frames(stream(mvc, "你能做什么？", List.of(), "task-plain"));
            assertThat(frames).extracting(Frame::event).contains("thinking", "result");
            assertThat(frames.get(frames.size() - 1).event()).isEqualTo("result");
            JsonNode result = frames.get(frames.size() - 1).data();
            assertThat(result.get("text").asText()).isEqualTo("我可以帮你查需求、建需求。");
            assertThat(result.get("status").asText()).isEqualTo("COMPLETED");
            assertThat(result.get("steps").size()).isEqualTo(frames.stream()
                    .filter(f -> "thinking".equals(f.event())).count());

            ChatResponse sync = holder[0].invokeSync(
                    new ChatRequest("s2", "你能做什么？", List.of(), 8), false);
            assertThat(result.get("text").asText()).isEqualTo(sync.text());
            assertThat(result.get("status").asText()).isEqualTo(sync.status().name());
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void plainAnswerStreamsTextDeltasBeforeAuthoritativeResult() throws Exception {
        String answer = "我可以帮你查需求、建需求。";
        ModelGateway gateway = new ModelGateway() {
            @Override
            public ModelResponse chat(java.util.List<ModelMessage> messages, ModelOptions options) {
                throw new AssertionError("流式链路应走 streamChat");
            }

            @Override
            public ModelResponse streamChat(java.util.List<ModelMessage> messages, ModelOptions options,
                                            java.util.function.Consumer<String> onDelta) {
                String json = "{\"tool\":null,\"answer\":\"" + answer + "\"}";
                for (int i = 0; i < json.length(); i += 8) {
                    onDelta.accept(json.substring(i, Math.min(json.length(), i + 8)));
                }
                return ModelResponse.ok(json, 10, 8, "mock");
            }
        };
        MockMvc mvc = mvc(runtime(gateway), new ChatTurnOrchestrator[1]);

        TraceContext.set("trace-1", "task-delta", "u1");
        try {
            List<Frame> frames = frames(stream(mvc, "你能做什么？", List.of(), "task-delta"));
            assertThat(frames.get(frames.size() - 1).event()).isEqualTo("result");
            List<Frame> deltas = frames.stream().filter(f -> "text-delta".equals(f.event())).toList();
            assertThat(deltas).isNotEmpty();
            assertThat(String.join("", deltas.stream().map(f -> f.data().get("delta").asText()).toList()))
                    .isEqualTo(answer);
            int resultIndex = frames.size() - 1;
            int lastDeltaIndex = frames.indexOf(deltas.get(deltas.size() - 1));
            assertThat(lastDeltaIndex).isLessThan(resultIndex);
            assertThat(frames).filteredOn(f -> "text-delta".equals(f.event()))
                    .allMatch(f -> !f.data().has("reset") || !f.data().get("reset").asBoolean());
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void toolExecutionEmitsEarlierThinkingFrames() throws Exception {
        ModelGateway gateway = (messages, options) ->
                ModelResponse.ok("{\"tool\":\"rdmp_requirement_query\",\"arguments\":{\"size\":20}}", 10, 8, "mock");
        MockMvc mvc = mvc(runtime(gateway), new ChatTurnOrchestrator[1]);

        TraceContext.set("trace-1", "task-query", "u1");
        try {
            List<Frame> frames = frames(stream(mvc, "有哪些需求", List.of(), "task-query"));
            assertThat(frames).extracting(Frame::event).startsWith("thinking");
            assertThat(frames.get(frames.size() - 1).event()).isEqualTo("result");
            JsonNode result = frames.get(frames.size() - 1).data();
            assertThat(result.get("text").asText()).contains("结论：", "查询需求");
            assertThat(result.get("status").asText()).isEqualTo("COMPLETED");
            assertThat(frames).filteredOn(f -> "thinking".equals(f.event()))
                    .extracting(f -> f.data().get("phase").asText())
                    .contains("UNDERSTAND", "ACT", "OBSERVE");
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void clarificationEndsWithResultFrame() throws Exception {
        ModelGateway gateway = (messages, options) ->
                ModelResponse.ok("{\"tool\":\"rdmp_requirement_create\",\"arguments\":{\"priority\":\"P2\"}}", 10, 8, "mock");
        MockMvc mvc = mvc(runtime(gateway), new ChatTurnOrchestrator[1]);

        TraceContext.set("trace-1", "task-clarify", "u1");
        try {
            List<Frame> frames = frames(stream(mvc, "帮我建一条需求", List.of("rdmp_requirement_create"), "task-clarify"));
            JsonNode result = frames.get(frames.size() - 1).data();
            assertThat(result.get("status").asText()).isEqualTo("NEEDS_CLARIFICATION");
            assertThat(result.get("clarification").get("fields").get(0).asText()).isEqualTo("需求标题");
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void unauthorizedWriteEndsWithDegradedResultFrame() throws Exception {
        ModelGateway gateway = (messages, options) ->
                ModelResponse.ok("{\"tool\":\"rdmp_requirement_create\",\"arguments\":{\"title\":\"登录失败重试\"}}", 10, 8, "mock");
        MockMvc mvc = mvc(runtime(gateway), new ChatTurnOrchestrator[1]);

        TraceContext.set("trace-1", "task-denied", "u1");
        try {
            List<Frame> frames = frames(stream(mvc, "帮我建一条需求，标题：登录失败重试", List.of(), "task-denied"));
            JsonNode result = frames.get(frames.size() - 1).data();
            assertThat(result.get("degraded").asBoolean()).isTrue();
            assertThat(result.get("degradeReason").asText()).isEqualTo("需要授权");
            assertThat(result.get("text").asText()).contains("需要先授权");
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void modelFailureEndsWithDegradedResultFrameAndTraceId() throws Exception {
        ModelGateway gateway = (messages, options) -> {
            throw new IllegalStateException("connect timed out to 10.0.0.1");
        };
        MockMvc mvc = mvc(runtime(gateway), new ChatTurnOrchestrator[1]);

        TraceContext.set("trace-1", "task-fail", "u1");
        try {
            List<Frame> frames = frames(stream(mvc, "你能做什么？", List.of(), "task-fail"));
            JsonNode result = frames.get(frames.size() - 1).data();
            assertThat(result.get("degraded").asBoolean()).isTrue();
            assertThat(result.get("text").asText()).contains("追踪号：trace-1")
                    .doesNotContain("Exception", "10.0.0.1");
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void explicitTaskIdReplaysResultWithoutNewThinkingFrames() throws Exception {
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(gateway.chat(any(), any()))
                .thenReturn(ModelResponse.ok("{\"tool\":null,\"answer\":\"已记下。\"}", 10, 8, "mock"));
        Mockito.when(gateway.streamChat(any(), any(), any()))
                .thenAnswer(inv -> gateway.chat(inv.getArgument(0), inv.getArgument(1)));
        MockMvc mvc = mvc(runtime(gateway), new ChatTurnOrchestrator[1]);

        TraceContext.set("trace-1", "task-replay", "u1");
        try {
            List<Frame> first = frames(stream(mvc, "你能做什么？", List.of(), "task-replay"));
            List<Frame> second = frames(stream(mvc, "你能做什么？", List.of(), "task-replay"));
            assertThat(first).extracting(Frame::event).contains("thinking", "result");
            assertThat(second).extracting(Frame::event).containsExactly("result");
            assertThat(second.get(0).data()).isEqualTo(first.get(first.size() - 1).data());
            Mockito.verify(gateway, Mockito.times(1)).chat(any(), any());
        } finally {
            TraceContext.clear();
        }
    }

    @Test
    void 缓存命中路径留下INFO且无error帧() throws Exception {
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(gateway.chat(any(), any()))
                .thenReturn(ModelResponse.ok("{\"tool\":null,\"answer\":\"已记下。\"}", 10, 8, "mock"));
        Mockito.when(gateway.streamChat(any(), any(), any()))
                .thenAnswer(inv -> gateway.chat(inv.getArgument(0), inv.getArgument(1)));
        MockMvc mvc = mvc(runtime(gateway), new ChatTurnOrchestrator[1]);

        // 例外说明（add-gateway-observability）：断言日志内容需 logback 具体 Logger 挂 ListAppender
        Logger controllerLogger = (Logger) LoggerFactory.getLogger(ChatStreamController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        controllerLogger.addAppender(appender);
        TraceContext.set("trace-1", "task-cache", "u1");
        try {
            List<Frame> first = frames(stream(mvc, "你能做什么？", List.of(), "task-cache"));
            List<Frame> second = frames(stream(mvc, "你能做什么？", List.of(), "task-cache"));

            assertThat(first).extracting(Frame::event).doesNotContain("error");
            assertThat(second).extracting(Frame::event).containsExactly("result");
            List<ILoggingEvent> hits = appender.list.stream()
                    .filter(e -> e.getLevel() == Level.INFO && e.getFormattedMessage().startsWith("chat.stream"))
                    .toList();
            assertThat(hits).hasSize(2);
            assertThat(hits.get(0).getFormattedMessage()).contains("traceId=trace-1", "cached=false");
            assertThat(hits.get(1).getFormattedMessage()).contains("traceId=trace-1", "cached=true");
        } finally {
            controllerLogger.detachAppender(appender);
            appender.stop();
            TraceContext.clear();
        }
    }
}

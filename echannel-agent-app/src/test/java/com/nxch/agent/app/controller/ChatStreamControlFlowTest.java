package com.nxch.agent.app.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.app.dto.ChatRequest;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.AnswerStream;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.InterjectionUpdate;
import com.nxch.agent.core.runtime.ThinkingEvent;
import com.nxch.agent.core.runtime.TurnControl;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.TraceIdFilter;
import org.junit.jupiter.api.AfterEach;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 流式链路中的插话帧、取消终态与断连取消联动。 */
class ChatStreamControlFlowTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private record Frame(String event, JsonNode data) {
    }

    private static final class ControlRuntime implements AgentRuntime {
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicBoolean sawCancel = new AtomicBoolean();

        @Override
        public AgentReply invoke(AgentRequest request, ToolContext context) {
            throw new UnsupportedOperationException();
        }

        @Override
        public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                       java.util.function.Consumer<ThinkingEvent> progress,
                                       AnswerStream answer, TurnControl control,
                                       java.util.function.Consumer<InterjectionUpdate> sink) {
            started.countDown();
            if (progress != null) {
                progress.accept(new ThinkingEvent(1, "UNDERSTAND", "理解你的需求", 0));
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!control.isCancelled() && !control.hasPending() && System.nanoTime() < deadline) {
                sleep(10);
            }
            if (control.isCancelled()) {
                sawCancel.set(true);
                control.markWriteOccurred();
                return new AgentReply(request.sessionId(), "部分正文", List.of(), Confidence.LOW,
                        List.of(), Usage.unavailable(), false, null, TurnStatus.CANCELLED,
                        List.of("理解你的需求"), null);
            }
            List<InterjectionUpdate> drained = control.drainPending();
            control.markApplied(drained, "MODEL_CALL_BOUNDARY");
            return new AgentReply(request.sessionId(), "已并入补充", List.of(), Confidence.HIGH,
                    List.of(), Usage.unavailable(), false, null, TurnStatus.COMPLETED, List.of(), null);
        }
    }

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static MockMvc mvc(ChatTurnOrchestrator[] holder, List<SseEmitter> emitters) {
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(new ControlRuntime(),
                new InMemorySessionStore(120), AgentProperties.testDefaults(),
                Mockito.mock(ConversationHistoryStore.class), new DefaultMasker());
        holder[0] = orchestrator;
        ChatStreamController controller = new ChatStreamController(orchestrator,
                AgentProperties.testDefaults(), Thread.ofVirtual()::start, timeout -> {
            SseEmitter emitter = new SseEmitter(timeout);
            emitters.add(emitter);
            return emitter;
        });
        return MockMvcBuilders.standaloneSetup(controller,
                new ChatTurnControlController(orchestrator)).build();
    }

    private static MvcResult startStream(MockMvc mvc, String sessionId, String input, String taskId) throws Exception {
        Map<String, Object> body = Map.of("sessionId", sessionId, "input", input,
                "allowedTools", List.of(), "maxRounds", 8);
        TraceContext.set("trace-1", taskId, "u1");
        return mvc.perform(post("/api/v1/chat/stream")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(TraceIdFilter.TASK_HEADER, taskId)
                        .content(MAPPER.writeValueAsString(body)))
                .andExpect(request().asyncStarted())
                .andReturn();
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
                frames.add(new Frame(event, MAPPER.readTree(data)));
            }
        }
        return frames;
    }

    @Test
    void interjectionFramesArriveInOrderBeforeResult() throws Exception {
        ChatTurnOrchestrator[] holder = new ChatTurnOrchestrator[1];
        List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
        MockMvc mvc = mvc(holder, emitters);
        MvcResult started = startStream(mvc, "s1", "原始问题", "task-interject");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        ChatTurnOrchestrator.InterjectionOutcome outcome = null;
        while (System.nanoTime() < deadline) {
            outcome = holder[0].interject("u1", "s1", "task-interject", "只看评审中的需求");
            if (outcome.accepted()) {
                break;
            }
            sleep(20);
        }
        assertThat(outcome).isNotNull();
        assertThat(outcome.accepted()).isTrue();
        List<Frame> frames = frames(mvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn());
        List<String> events = frames.stream().map(Frame::event).toList();
        assertThat(events).contains("thinking", "interjection-accepted", "interjection-applied", "result");
        assertThat(events.indexOf("interjection-accepted")).isLessThan(events.indexOf("interjection-applied"));
        assertThat(events.indexOf("interjection-applied")).isLessThan(events.indexOf("result"));
        assertThat(events.get(events.size() - 1)).isEqualTo("result");
    }

    @Test
    void explicitCancelEndsWithSingleCancelledFrameAndNoResult() throws Exception {
        ChatTurnOrchestrator[] holder = new ChatTurnOrchestrator[1];
        List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
        MockMvc mvc = mvc(holder, emitters);
        MvcResult started = startStream(mvc, "s2", "原始问题", "task-cancel");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            ChatTurnOrchestrator.CancelOutcome outcome = holder[0].cancelActiveTurn(
                    "u1", "s2", "task-cancel", "USER_STOPPED");
            if (outcome.cancelled()) {
                break;
            }
            sleep(20);
        }
        List<Frame> frames = frames(mvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn());
        List<String> events = frames.stream().map(Frame::event).toList();
        assertThat(events).contains("cancelled");
        assertThat(events).doesNotContain("result");
        assertThat(events).filteredOn("cancelled"::equals).hasSize(1);
        JsonNode cancelled = frames.get(frames.size() - 1).data();
        assertThat(cancelled.get("reason").asText()).isEqualTo("USER_STOPPED");
        assertThat(cancelled.get("writeOccurred").asBoolean()).isTrue();
        assertThat(cancelled.get("partialText").asText()).isEqualTo("部分正文");
    }

    @Test
    void emitterCompletionTriggersClientDisconnectedCancellation() throws Exception {
        ChatTurnOrchestrator[] holder = new ChatTurnOrchestrator[1];
        List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
        MockMvc mvc = mvc(holder, emitters);
        MvcResult started = startStream(mvc, "s3", "原始问题", "task-disconnect");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (emitters.isEmpty() && System.nanoTime() < deadline) {
            sleep(10);
        }
        assertThat(emitters).isNotEmpty();
        emitters.get(0).complete();
        long goneDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        boolean gone = false;
        while (System.nanoTime() < goneDeadline) {
            if (!holder[0].cancelActiveTurn("u1", "s3", "task-disconnect", "USER_STOPPED").cancelled()) {
                gone = true;
                break;
            }
            sleep(20);
        }
        assertThat(gone).as("客户端断连后活动轮应被取消并注销").isTrue();
        try {
            mvc.perform(asyncDispatch(started));
        } catch (Exception ignored) {
            // 已完成 emitter 的回调可能使异步请求提前结束
        }
    }
}

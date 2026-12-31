package com.nxch.agent.runtime.agui;

import com.nxch.agent.core.agui.AguiProtocol;
import com.nxch.agent.core.agui.AguiProtocol.AguiEvent;
import com.nxch.agent.core.agui.AguiProtocol.RunRequest;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.AnswerStream;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.ThinkingEvent;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

/**
 * AG-UI 事件流：帧类型、用户可见边界与中断恢复语义。
 */
class AguiRuntimeEndpointTest {

    @Test
    @DisplayName("阶段事件仅映射为中文摘要帧，不泄露内部标识")
    void thinkingFramesContainOnlyUserFacingSummary() {
        List<AguiEvent> frames = AguiEventMapper.thinking("thread-1", "run-1",
                new ThinkingEvent(1, "UNDERSTAND", "正在核对历史需求", 12L));

        assertThat(frames).extracting(AguiEvent::type).containsExactly(
                AguiProtocol.REASONING_MESSAGE_START,
                AguiProtocol.REASONING_MESSAGE_CONTENT,
                AguiProtocol.REASONING_MESSAGE_END,
                AguiProtocol.CUSTOM);
        assertThat(frames.get(1).delta()).isEqualTo("正在核对历史需求");
        assertThat(frames.get(1).delta()).doesNotContain("ToolNotAllowed", "prompt", "SystemMessage");
    }

    @Test
    @DisplayName("写操作待授权时 RUN_FINISHED 携带 interrupts[] 与 resume[]")
    void interruptedReplyEmitsInterruptsAndResume() {
        AgentReply reply = AgentReply.degraded("t1", "这项操作会修改数据，需要先授权。", "ToolNotAllowed / 授权");

        List<AguiEvent> frames = AguiEventMapper.reply("thread-1", "run-1", reply);

        assertThat(frames).extracting(AguiEvent::type).contains(
                AguiProtocol.TOOL_CALL_START, AguiProtocol.TOOL_CALL_END,
                AguiProtocol.TEXT_MESSAGE_START, AguiProtocol.TEXT_MESSAGE_CONTENT,
                AguiProtocol.TEXT_MESSAGE_END, AguiProtocol.RUN_FINISHED);
        AguiEvent finished = frames.get(frames.size() - 1);
        assertThat(finished.outcome()).containsEntry("status", "interrupted");
        assertThat(finished.outcome()).containsKeys("interrupts", "resume");
        assertThat(finished.outcome().get("interrupts").toString()).contains("APPROVE", "REJECT");
        assertThat(frames.stream().map(AguiEvent::delta).filter(Objects::nonNull).toList())
                .noneMatch(s -> s.contains("ToolNotAllowed"));
    }

    @Test
    @DisplayName("正常完成不包含中断项")
    void completedReplyHasNoInterrupts() {
        AgentReply reply = new AgentReply("t2", "已查询到 3 条需求", List.of(), Confidence.HIGH,
                List.of(), Usage.unavailable(), false, null, TurnStatus.COMPLETED, List.of(), null);

        List<AguiEvent> frames = AguiEventMapper.reply("thread-2", "run-2", reply);
        AguiEvent finished = frames.get(frames.size() - 1);

        assertThat(finished.outcome()).containsEntry("status", "completed");
        assertThat(finished.outcome().get("interrupts").toString()).isEqualTo("[]");
        assertThat(AguiEventMapper.hasInterrupt(reply)).isFalse();
    }

    @Test
    @DisplayName("resume 驳回时不执行运行时，直接终止且零写入")
    void rejectedResumeDoesNotInvokeRuntime() {
        AgentRuntimeStub stub = new AgentRuntimeStub(null);
        AguiRuntimeEndpoint endpoint = new AguiRuntimeEndpoint(stub);

        MockHttpServletResponse response = new MockHttpServletResponse();
        endpoint.stream(new RunRequest("thread-3", "run-3", "",
                List.of(new AguiProtocol.Resume("thread-3-write-confirm", "REJECT", "")), Map.of()),
                "user-1", "trace-1", null, response);

        assertThat(stub.invocations).isZero();
        assertThat(response.getHeader("X-Accel-Buffering")).isEqualTo("no");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-cache");
    }

    @Test
    @DisplayName("流式正文按同一 messageId 增量送达，终态不重复整段")
    void streamsTextDeltasAndDoesNotDuplicateFullText() throws Exception {
        AgentReply reply = new AgentReply("t4", "你好，世界", List.of(), Confidence.HIGH,
                List.of(), Usage.unavailable(), false, null, TurnStatus.COMPLETED, List.of(), null);
        AgentRuntimeStub stub = new AgentRuntimeStub(reply, List.of("你好", "，世界"));

        String body = streamBody(stub, "{\"threadId\":\"thread-4\",\"runId\":\"run-4\",\"message\":\"你好\"}");

        assertThat(body).contains("TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END", "RUN_FINISHED");
        assertThat(countOccurrences(body, "\"type\":\"TEXT_MESSAGE_CONTENT\"")).isEqualTo(2);
        assertThat(body).doesNotContain("\"delta\":\"你好，世界\"");
        assertThat(body).contains("\"delta\":\"你好\"").contains("\"delta\":\"，世界\"");
    }

    @Test
    @DisplayName("正文增量与最终回复不一致时终态整段覆盖")
    void mismatchedStreamedTextFallsBackToFullReplyFrame() throws Exception {
        AgentReply reply = new AgentReply("t5", "完整降级回复", List.of(), Confidence.LOW,
                List.of(), Usage.unavailable(), true, "truncated", TurnStatus.DEGRADED, List.of(), null);
        AgentRuntimeStub stub = new AgentRuntimeStub(reply, List.of("部分"));

        String body = streamBody(stub, "{\"threadId\":\"thread-5\",\"runId\":\"run-5\",\"message\":\"写一份长报告\"}");

        assertThat(body).contains("\"delta\":\"完整降级回复\"");
    }

    private static String streamBody(AgentRuntimeStub stub, String requestJson) throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new AguiRuntimeEndpoint(stub)).build();
        MvcResult started = mvc.perform(post("/agui")
                        .contentType(MediaType.APPLICATION_JSON).content(requestJson))
                .andExpect(request().asyncStarted())
                .andReturn();
        return mvc.perform(asyncDispatch(started)).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static int countOccurrences(String body, String token) {
        int count = 0;
        int index = 0;
        while ((index = body.indexOf(token, index)) >= 0) {
            count++;
            index += token.length();
        }
        return count;
    }

    private static class AgentRuntimeStub implements AgentRuntime {
        final AgentReply reply;
        final List<String> deltas;
        int invocations;

        AgentRuntimeStub(AgentReply reply) {
            this(reply, List.of());
        }

        AgentRuntimeStub(AgentReply reply, List<String> deltas) {
            this.reply = reply;
            this.deltas = deltas;
        }

        @Override
        public AgentReply invoke(AgentRequest request, ToolContext context) {
            invocations++;
            return reply;
        }

        @Override
        public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                       Consumer<ThinkingEvent> progress) {
            invocations++;
            return reply;
        }

        @Override
        public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                       Consumer<ThinkingEvent> progress, AnswerStream answer) {
            invocations++;
            if (answer != null) {
                deltas.forEach(answer::delta);
            }
            return reply;
        }
    }
}

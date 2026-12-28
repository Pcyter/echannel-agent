package com.nxch.agent.app.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.dialogue.AgentScopeDialogueRuntime;
import com.nxch.agent.runtime.rdmp.RdmpClient;
import com.nxch.agent.runtime.dto.RdmpDtos;
import com.nxch.agent.runtime.rdmp.RequirementApproveTool;
import com.nxch.agent.runtime.rdmp.RequirementCreateTool;
import com.nxch.agent.runtime.rdmp.RequirementQueryTool;
import com.nxch.agent.runtime.rdmp.RequirementRejectTool;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelResponse;
import java.time.LocalDateTime;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 9.1 集成回放：本轮真实缺陷对话脚本在 /chat 与 /chat/stream 两端各走一遍，
 * 断言两端输出一致，且旧缺陷不复现——不重复追问、不用「查询 0 条」结论顶替审批、
 * 不把内部参数当业务事实、驳回带意见一次成功、纠正话术触发只读核对而非机械重复追问。
 */
class DialogueReplayContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String SESSION = "replay-1";
    private static final String REQ_CODE = "REQ-20261213-0006";
    private static final long REQ_ID = 66L;

    private record Frame(String event, JsonNode data) {
    }

    // ---------- 客户端桩 ----------

    private static RdmpDtos.RequirementView view(long id, String code, String status, int version) {
        return new RdmpDtos.RequirementView(
                id, code, "手厅登录失败重试", null, "FEATURE", "P2", status,
                "alice", "anonymous", null, null, null, version, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0));
    }

    /**
     * 按对话脚本顺序返回平台状态：
     * 审批前 REVIEWING/v3 → 审批后 SCHEDULED/v4 → 驳回目标（另一条）REVIEWING/v1 → 驳回后 REJECTED/v2。
     */
    private static RdmpClient scriptedClient() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        AtomicInteger step = new AtomicInteger();
        // 7 参：实体解析器的 reqCode 精确查询
        Mockito.when(client.page(any(), any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenAnswer(inv -> {
                    String reqCode = inv.getArgument(4);
                    if (REQ_CODE.equals(reqCode)) {
                        int s = step.get();
                        return new PageResult<>(1L, 1, 20,
                                List.of(view(REQ_ID, REQ_CODE, s >= 1 ? "SCHEDULED" : "REVIEWING", s >= 1 ? 4 : 3)));
                    }
                    if ("REQ-20261226-0008".equals(reqCode)) {
                        int s = step.get();
                        return new PageResult<>(1L, 1, 20,
                                List.of(view(88L, "REQ-20261226-0008", s >= 2 ? "REJECTED" : "REVIEWING", s >= 2 ? 2 : 1)));
                    }
                    return new PageResult<>(0L, 1, 20, List.of());
                });
        // 6 参：查询工具（无 reqCode），高优先级返回 0 条，复现原缺陷场景
        Mockito.when(client.page(any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(0L, 1, 20, List.of()));
        // U07 详情（纠正核对）：审批已生效后返回 SCHEDULED/v4，驳回目标走另一条
        Mockito.when(client.detail(REQ_ID)).thenAnswer(inv -> new RdmpDtos.RequirementDetail(
                view(REQ_ID, REQ_CODE, step.get() >= 1 ? "SCHEDULED" : "REVIEWING", step.get() >= 1 ? 4 : 3), null, null, null));
        Mockito.when(client.detail(88L)).thenAnswer(inv -> new RdmpDtos.RequirementDetail(
                view(88L, "REQ-20261226-0008", step.get() >= 2 ? "REJECTED" : "REVIEWING", step.get() >= 2 ? 2 : 1), null, null, null));
        // 8084 写接口按脚本推进
        Mockito.when(client.transition(Mockito.eq(REQ_ID), any(), anyString()))
                .thenAnswer(inv -> {
                    step.incrementAndGet();
                    String action = inv.getArgument(1) instanceof RdmpDtos.TransitionRequest tr ? tr.action() : "approve";
                    return view(REQ_ID, REQ_CODE, "reject".equals(action) ? "REJECTED" : "SCHEDULED", step.get() >= 4 ? 4 : 4);
                });
        Mockito.when(client.transition(Mockito.eq(88L), any(), anyString()))
                .thenAnswer(inv -> {
                    step.incrementAndGet();
                    return view(88L, "REQ-20261226-0008", "REJECTED", 2);
                });
        return client;
    }

    /**
     * 按最近一条用户消息匹配本轮输入，返回与原缺陷对话对应的模型行为——
     * 查询轮给带自造参数的工具调用；审批/纠正/驳回轮给「无工具的文本」，让运行时编排接管；
     * 其余按能力询问作答。
     */
    private static ModelGateway scriptedModel() {
        return (messages, options) -> {
            String lastUser = null;
            for (var m : messages) {
                if ("user".equals(m.role())) {
                    lastUser = m.content();
                }
            }
            String input = lastUser == null ? "" : lastUser;
            if (input.contains("高优先级")) {
                return ModelResponse.ok("{\"tool\":\"rdmp_requirement_query\",\"arguments\":{\"priority\":\"P1\",\"page\":1,\"size\":20}}", 10, 8, "mock");
            }
            if (input.contains("审批") || input.contains("驳回") || input.contains("提交过")) {
                return ModelResponse.ok("{\"tool\":null,\"answer\":\"请告诉我需求编号。\"}", 10, 8, "mock");
            }
            return ModelResponse.ok("{\"tool\":null,\"answer\":\"我是电子渠道需求助手，可以查询、新增、审批、驳回需求。\"}", 10, 8, "mock");
        };
    }

    private static AgentScopeDialogueRuntime runtime(RdmpClient client, ModelGateway gateway) {
        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client),
                new RequirementApproveTool(client), new RequirementRejectTool(client)));
        return new AgentScopeDialogueRuntime(gateway, registry,
                new InMemorySessionStore(120), AgentProperties.defaults());
    }

    private record Endpoints(MockMvc mvc, ChatController sync) {
    }

    private static Endpoints endpoints(RdmpClient client, ModelGateway gateway) {
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(
                runtime(client, gateway), new InMemorySessionStore(120), AgentProperties.defaults(),
                Mockito.mock(ConversationHistoryStore.class), new DefaultMasker());
        ChatStreamController stream = new ChatStreamController(
                orchestrator, AgentProperties.defaults(), Runnable::run, SseEmitter::new);
        return new Endpoints(MockMvcBuilders.standaloneSetup(stream, new ChatController(orchestrator)).build(),
                new ChatController(orchestrator));
    }

    private static List<String> reviewTools() {
        return List.of("rdmp_requirement_query", "rdmp_requirement_approve", "rdmp_requirement_reject");
    }

    // ---------- 通用脚本：两轮同一会话，/chat 与 /chat/stream 各自完整走一遍 ----------

    private record TurnResult(String text, String status, List<String> steps, JsonNode raw) {
    }

    /** 与旧缺陷对话对齐的脚本：能力询问 → 高优先级查询 → 做审批 REQ-…-0006 → “上一步已经提交过了” → 驳回带意见 → 再审批编码。 */
    private List<TurnResult> playScript(Endpoints endpoints, boolean streaming) throws Exception {
        List<TurnResult> out = new ArrayList<>();
        // 1. 能力询问（文本应答，不出现内部参数）
        out.add(turn(endpoints, streaming, "你能做什么？", List.of()));
        // 2. 高优先级查询（查询 0 条时不得把模型自造参数记为事实，也不得静默失败）
        out.add(turn(endpoints, streaming, "帮我查一下高优先级的需求", List.of("rdmp_requirement_query")));
        // 3. 做审批 REQ-20261213-0006（编码解析 + 编排流转，不重复追问纯数字 id）
        out.add(turn(endpoints, streaming, "做审批 " + REQ_CODE, reviewTools()));
        // 4. 上一步已经提交过了（纠正话术 → 只读核对，不重复写、不机械追问）
        out.add(turn(endpoints, streaming, "上一步已经提交过了", reviewTools()));
        // 5. 驳回 REQ-20261226-0008 带意见（一次成功，意见必填已在前几轮验证）
        out.add(turn(endpoints, streaming, "驳回 REQ-20261226-0008，驳回意见：需求描述不完整，缺少验收标准", reviewTools()));
        // 6. 再次审批 REQ-20261213-0006（已排期 → 预检拒绝，可读说明，非重复追问）
        out.add(turn(endpoints, streaming, "做审批 " + REQ_CODE, reviewTools()));
        return out;
    }

    private TurnResult turn(Endpoints endpoints, boolean streaming, String input, List<String> allowed) throws Exception {
        Map<String, Object> body = Map.of("sessionId", SESSION, "input", input,
                "allowedTools", allowed, "maxRounds", 8);
        TraceContext.set("trace-replay", "task-replay", "u1");
        JsonNode result;
        if (streaming) {
            var request = post("/api/v1/chat/stream")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(MAPPER.writeValueAsString(body));
            MvcResult started = endpoints.mvc().perform(request)
                    .andExpect(request().asyncStarted())
                    .andReturn();
            MvcResult done = endpoints.mvc().perform(asyncDispatch(started))
                    .andExpect(status().isOk())
                    .andReturn();
            List<Frame> frames = frames(done);
            assertThat(frames).extracting(Frame::event).contains("result");
            result = frames.get(frames.size() - 1).data();
        } else {
            MvcResult done = endpoints.mvc().perform(post("/api/v1/chat")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(MAPPER.writeValueAsString(body)))
                    .andExpect(status().isOk())
                    .andReturn();
            JsonNode envelope = MAPPER.readTree(done.getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertThat(envelope.get("code").asInt()).isZero();
            result = envelope.get("data");
        }
        return new TurnResult(result.get("text").asText(), result.get("status").asText(),
                stepsOf(result), result);
    }

    private static List<String> stepsOf(JsonNode result) {
        List<String> steps = new ArrayList<>();
        if (result.has("steps") && result.get("steps").isArray()) {
            result.get("steps").forEach(s -> steps.add(s.asText()));
        }
        return steps;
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

    // ---------- 断言 ----------

    private static void assertOldDefectsFixed(List<TurnResult> turns) {
        TurnResult capability = turns.get(0);
        TurnResult query = turns.get(1);
        TurnResult approve = turns.get(2);
        TurnResult correction = turns.get(3);
        TurnResult reject = turns.get(4);
        TurnResult reApprove = turns.get(5);

        // ① 能力询问：完整能力清单，不透出内部工具名
        assertThat(capability.text()).contains("查询", "新增", "审批", "驳回");
        assertNoInternalTerms(capability.text());
        // ② 高优先级查询 0 条：给出 0 条结论 + 下一步，不得把自造参数记为「已记下的信息」
        assertThat(query.text()).contains("查询到需求共 0 条");
        assertThat(query.status()).isEqualTo("COMPLETED");
        assertThat(query.text()).doesNotContain("已记下的信息：优先级=P1");
        assertNoInternalTerms(query.text());
        // ③ 编码审批：一次成功，不追问纯数字 id
        assertThat(approve.text()).contains("已审批需求", REQ_CODE, "→SCHEDULED");
        assertThat(approve.status()).isEqualTo("COMPLETED");
        assertThat(approve.text()).doesNotContain("请告诉我需求编号", "纯数字");
        assertNoInternalTerms(approve.text());
        // ④ 纠正话术：只读核对并说明已生效，不重复写、不机械追问
        assertThat(correction.text()).contains("已按需求平台当前数据核对", "已排期", "不需要重复提交");
        assertThat(correction.text()).doesNotContain("请告诉我需求编号");
        assertNoInternalTerms(correction.text());
        // ⑤ 驳回带意见：一次成功，意见体现在回执
        assertThat(reject.text()).contains("已驳回需求", "REQ-20261226-0008", "REJECTED", "驳回意见：需求描述不完整");
        assertThat(reject.status()).isEqualTo("COMPLETED");
        assertNoInternalTerms(reject.text());
        // ⑥ 已排期再审批：预检拒绝 + 可读说明，非重复追问
        assertThat(reApprove.text()).contains("不在评审中", "已排期");
        assertThat(reApprove.text()).doesNotContain("请告诉我需求编号");
        assertNoInternalTerms(reApprove.text());
    }

    private static void assertNoInternalTerms(String text) {
        // 注：审批/驳回回执中的 version=3→4 是产品设计的版本流转透明文案，不算内部参数泄露
        for (String term : List.of("rdmp_requirement_", "page=", "size=", "ToolNotAllowed",
                "ModelOutputIncomplete", "X-Task-Id", "MockMvc")) {
            assertThat(text).doesNotContain(term);
        }
    }

    // ---------- 用例 ----------

    @Test
    void chat端回放真实对话脚本() throws Exception {
        Endpoints endpoints = endpoints(scriptedClient(), scriptedModel());
        List<TurnResult> turns = playScript(endpoints, false);
        assertOldDefectsFixed(turns);
    }

    @Test
    void chatStream端回放真实对话脚本且两端一致() throws Exception {
        Endpoints endpoints = endpoints(scriptedClient(), scriptedModel());
        List<TurnResult> turns = playScript(endpoints, true);
        assertOldDefectsFixed(turns);

        // 两端一致性：同一脚本在 /chat 重放一遍，六轮 text/status 全部一致
        Endpoints syncEndpooints = endpoints(scriptedClient(), scriptedModel());
        List<TurnResult> syncTurns = playScript(syncEndpooints, false);
        for (int i = 0; i < turns.size(); i++) {
            assertThat(turns.get(i).text()).as("第 %d 轮文本", i + 1).isEqualTo(syncTurns.get(i).text());
            assertThat(turns.get(i).status()).as("第 %d 轮状态", i + 1).isEqualTo(syncTurns.get(i).status());
        }
    }
}

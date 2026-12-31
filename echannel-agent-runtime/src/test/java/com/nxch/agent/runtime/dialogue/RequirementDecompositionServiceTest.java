package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.model.ModelAccessDeniedException;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelInvocationException;
import com.nxch.agent.core.model.ModelMessage;
import com.nxch.agent.core.model.ModelOptions;
import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.dialogue.RequirementDecompositionService.DecompositionOutcome;
import com.nxch.agent.runtime.dialogue.RequirementDecompositionService.RequestBody;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** 需求结果解构服务：请求体收缩、守门调用、事实校验与降级收口。 */
class RequirementDecompositionServiceTest {

    private static final String VALID_JSON = """
            {
              "summary": "两条需求聚焦登录稳定性",
              "items": [
                {"reqCode":"REQ-1","title":"登录失败重试","objective":"提高成功率",
                 "subtasks":["增加重试"],"acceptanceCriteria":["3次内恢复"],
                 "risks":["重试风暴"],"impactScope":["认证服务"]},
                {"reqCode":"REQ-2","title":"手厅登录","objective":"统一入口",
                 "subtasks":[],"acceptanceCriteria":[],"risks":[],"impactScope":[]}
              ],
              "crossCutting": {"themes":["登录"],"dependencies":["认证改造"],"suggestedNextSteps":["确认限流"]}
            }
            """;

    @AfterEach
    void clearTrace() {
        TraceContext.clear();
    }

    private static AgentProperties properties(boolean enabled, int maxItems, int timeoutSeconds) {
        return new AgentProperties(null, null, null, null, null,
                new AgentProperties.Decomposition(enabled, maxItems, timeoutSeconds, 4096), null);
    }

    private static List<RequirementView> samples() {
        return List.of(
                new RequirementView(1L, "REQ-1", "登录失败重试", "描述1", "BUG", "P1", "REVIEWING",
                        "张三", "李四", "王五", null, null, 3, "张三", "张三", null, null),
                new RequirementView(2L, "REQ-2", "手厅登录", "描述2", "FEATURE", "P2", "DRAFT",
                        "张三", "李四", "王五", null, null, 1, "张三", "张三", null, null),
                new RequirementView(3L, "REQ-3", "签名过滤器", "描述3", "FEATURE", "P2", "DRAFT",
                        "张三", "李四", "王五", null, null, 1, "张三", "张三", null, null));
    }

    @Test
    void promptDefinesSchemaAndForbidsFabrication() {
        RequirementDecompositionService service = new RequirementDecompositionService(
                (messages, options) -> ModelResponse.degraded("unused", "mock", "unused"),
                properties(true, 10, 20));
        String prompt = ((String) readField(service, "systemPrompt"));
        assertThat(prompt).contains("summary", "items", "reqCode", "title", "objective", "subtasks",
                "acceptanceCriteria", "risks", "impactScope", "crossCutting", "themes",
                "dependencies", "suggestedNextSteps", "不得编造", "只输出一个合法 JSON");
    }

    @Test
    void requestBodyShrinksToWhitelistAndMaxItems() {
        RequirementDecompositionService service = new RequirementDecompositionService(
                (messages, options) -> ModelResponse.degraded("unused", "mock", "unused"),
                properties(true, 2, 20));
        RequestBody body = service.buildRequestBody(samples());

        assertThat(body.totalCount()).isEqualTo(3);
        assertThat(body.submittedCount()).isEqualTo(2);
        assertThat(body.truthByReqCode()).containsOnlyKeys("REQ-1", "REQ-2");
        assertThat(body.userMessage()).contains("REQ-1", "登录失败重试", "REQ-2");
        assertThat(body.userMessage()).doesNotContain("REQ-3", "updatedAt", "version", "createdAt");
    }

    @Test
    void guardedGatewayCalledWithTraceContextAndUsage() {
        AtomicReference<String> observedTrace = new AtomicReference<>();
        AtomicReference<ModelOptions> observedOptions = new AtomicReference<>();
        ModelGateway gateway = (messages, options) -> {
            observedTrace.set(TraceContext.traceIdOr("-"));
            observedOptions.set(options);
            return ModelResponse.ok(VALID_JSON, 120, 80, "qwen-plus");
        };
        RequirementDecompositionService service = new RequirementDecompositionService(
                gateway, properties(true, 10, 20));
        TraceContext.set("TRACE-DEC-1", "TASK-1", "USER-1");

        DecompositionOutcome outcome = service.decompose(samples(), false);

        assertThat(outcome.succeeded()).isTrue();
        assertThat(outcome.decomposedCount()).isEqualTo(2);
        assertThat(outcome.totalCount()).isEqualTo(3);
        assertThat(outcome.usage().promptTokens()).isEqualTo(120);
        assertThat(outcome.usage().completionTokens()).isEqualTo(80);
        assertThat(outcome.usage().model()).isEqualTo("qwen-plus");
        assertThat(observedTrace.get()).isEqualTo("TRACE-DEC-1");
        assertThat(observedOptions.get().maxTokens()).isEqualTo(4096);
        assertThat(TraceContext.traceIdOr("-")).isEqualTo("TRACE-DEC-1");
    }

    @Test
    void timeoutReturnsSkippedWithoutBlockingTurn() {
        ModelGateway slowGateway = (messages, options) -> {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return ModelResponse.ok(VALID_JSON, 1, 1, "mock");
        };
        RequirementDecompositionService service = new RequirementDecompositionService(
                slowGateway, properties(true, 10, 20));
        long started = System.nanoTime();

        DecompositionOutcome outcome = service.decompose(samples(), false, Duration.ofSeconds(1));

        long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
        assertThat(outcome.succeeded()).isFalse();
        assertThat(outcome.skipReason()).contains("超时");
        assertThat(elapsedMs).isLessThan(2500L);
    }

    @Test
    void parseToleratesFenceAndFiltersFabricatedItems() {
        String fenced = "```json\n" + """
                {
                  "summary": "概述",
                  "items": [
                    {"reqCode":"REQ-1","title":"登录失败重试","objective":"目标"},
                    {"reqCode":"REQ-2","title":"被篡改的标题","objective":"目标"},
                    {"reqCode":"REQ-FAKE","title":"不存在的需求","objective":"目标"}
                  ],
                  "crossCutting": {}
                }
                """ + "\n```";
        RequirementDecompositionService service = new RequirementDecompositionService(
                (messages, options) -> null, properties(true, 10, 20));
        Map<String, String> truth = Map.of("REQ-1", "登录失败重试", "REQ-2", "手厅登录");

        DecompositionOutcome outcome = service.validateAndParse(
                ModelResponse.ok(fenced, 10, 10, "qwen-plus"), truth, 2);

        assertThat(outcome.succeeded()).isTrue();
        assertThat(outcome.decomposedCount()).isEqualTo(1);
        assertThat(outcome.decomposition().items()).hasSize(1);
        assertThat(outcome.decomposition().items().getFirst().reqCode()).isEqualTo("REQ-1");
        assertThat(outcome.decomposition().items().getFirst().title()).isEqualTo("登录失败重试");
        assertThat(outcome.decomposition().items().getFirst().subtasks()).isEmpty();
        assertThat(outcome.decomposition().crossCutting().suggestedNextSteps()).isEmpty();
    }

    @Test
    void parseRejectsNonJsonEmptyAndMockText() {
        RequirementDecompositionService service = new RequirementDecompositionService(
                (messages, options) -> null, properties(true, 10, 20));
        Map<String, String> truth = Map.of("REQ-1", "登录失败重试");

        assertThat(service.validateAndParse(
                ModelResponse.ok("[MOCK] 模型通道为本地模拟，未调用真实大模型。", 1, 1, "mock"), truth, 1)
                .succeeded()).isFalse();
        assertThat(service.validateAndParse(ModelResponse.ok("", 1, 1, "qwen-plus"), truth, 1)
                .succeeded()).isFalse();
        assertThat(service.validateAndParse(ModelResponse.degraded("截断", "qwen-plus", "truncated"), truth, 1)
                .succeeded()).isFalse();
    }

    @Test
    void degradationCatchesDeniedInvocationTruncatedAndDisabled() {
        ModelGateway denied = (messages, options) -> {
            throw new ModelAccessDeniedException("L2 密钥拦截");
        };
        ModelGateway failing = (messages, options) -> {
            throw new ModelInvocationException("qwen", "timeout", null);
        };
        List<RequirementView> records = samples();

        assertThat(new RequirementDecompositionService(denied, properties(true, 10, 20))
                .decompose(records, false).succeeded()).isFalse();
        assertThat(new RequirementDecompositionService(failing, properties(true, 10, 20))
                .decompose(records, false).succeeded()).isFalse();
        assertThat(new RequirementDecompositionService(
                (messages, options) -> ModelResponse.ok(VALID_JSON, 1, 1, "qwen"),
                properties(true, 10, 20)).decompose(records, true).succeeded()).isFalse();
        assertThat(new RequirementDecompositionService(
                (messages, options) -> ModelResponse.ok(VALID_JSON, 1, 1, "qwen"),
                properties(false, 10, 20)).decompose(records, false).succeeded()).isFalse();
    }

    @Test
    void neverThrowsOnMalformedInput() {
        RequirementDecompositionService service = new RequirementDecompositionService(
                (messages, options) -> ModelResponse.ok("not json", 1, 1, "mock"),
                properties(true, 10, 20));
        List<Object> malformed = new ArrayList<>();
        malformed.add(Map.of("reqCode", "REQ-1", "title", "登录失败重试", "version", 9));
        malformed.add(Map.of("title", "无编号"));

        DecompositionOutcome outcome = service.decompose(malformed, false);
        assertThat(outcome.succeeded()).isFalse();
    }

    private static Object readField(Object target, String name) {
        try {
            var field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}

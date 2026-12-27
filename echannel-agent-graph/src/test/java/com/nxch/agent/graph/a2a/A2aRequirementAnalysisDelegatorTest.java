package com.nxch.agent.graph.a2a;

import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.AgentCard;
import com.nxch.agent.core.a2a.A2aProtocol.AgentInterface;
import com.nxch.agent.core.a2a.A2aProtocol.AgentSkill;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis;
import com.nxch.agent.graph.config.GraphA2aProperties;
import com.nxch.agent.graph.workflow.A2aDelegationException;
import com.nxch.agent.graph.workflow.RequirementAnalysisDelegator.AnalysisCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A2A 需求分析委托适配器：AgentCard 发现、只读授权、轮询、幂等与失败口径。
 */
class A2aRequirementAnalysisDelegatorTest {

    private static AgentCard card(boolean withSkill) {
        return new AgentCard("echannel-agent-runtime", "问答运行时", "http://localhost:8082/a2a",
                "1.0.0", "1.0", "JSONRPC",
                List.of(new AgentInterface("JSONRPC", "1.0", "http://localhost:8082/a2a")),
                Map.of(),
                withSkill ? List.of(new AgentSkill("requirement_analysis", "需求分析委托",
                        "只读分析", List.of("analysis"))) : List.of(),
                List.of("text/plain"), List.of("application/json"));
    }

    private static Map<String, Object> task(String state, RequirementAnalysis analysis) {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("state", state);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", "a2a-analyze-wf-1");
        result.put("status", status);
        if (analysis != null) {
            result.put("metadata", A2aProtocol.analysisMetadata(analysis));
        }
        return result;
    }

    private static AnalysisCommand command() {
        return new AnalysisCommand("wf-1", "标题", "描述", "P1", "trace-1", "user-1");
    }

    private static GraphA2aProperties properties(boolean enabled, long timeoutMs) {
        return new GraphA2aProperties("http://localhost:8085", "http://localhost:8082", timeoutMs, enabled);
    }

    @Test
    @DisplayName("委托成功：空写授权、确定性任务标识与结构化产物")
    void delegatesWithReadOnlyContext() {
        List<Map<String, Object>> captured = new ArrayList<>();
        List<A2aClient.A2aCallContext> contexts = new ArrayList<>();
        A2aClient client = new A2aClient() {
            @Override
            public AgentCard discover() {
                return card(true);
            }

            @Override
            public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams,
                                               A2aCallContext context) {
                captured.add(new LinkedHashMap<>(extraParams));
                contexts.add(context);
                return JsonRpcResponse.ok("1", task("completed", new RequirementAnalysis(
                        "COMPLETED", "建议补充对账周期", List.of("口径不齐"),
                        List.of("明确字段"), "a2a-analyze-wf-1")));
            }

            @Override
            public JsonRpcResponse getTask(String taskId, A2aCallContext context) {
                return JsonRpcResponse.fail("1", -32602, "不应轮询", "trace-1");
            }
        };

        RequirementAnalysis result = new A2aRequirementAnalysisDelegator(
                client, properties(true, 1000)).analyze(command());

        assertThat(result).isNotNull();
        assertThat(result.status()).isEqualTo("COMPLETED");
        assertThat(result.summary()).isEqualTo("建议补充对账周期");
        assertThat(captured).hasSize(1);
        assertThat(captured.get(0)).containsEntry("taskId", "a2a-analyze-wf-1")
                .containsEntry(A2aProtocol.PARAM_ANALYSIS_MODE, A2aProtocol.SKILL_REQUIREMENT_ANALYSIS)
                .containsEntry(A2aProtocol.PARAM_REQUIREMENT_TITLE, "标题");
        assertThat(contexts.get(0).allowedTools()).isEmpty();
        assertThat(contexts.get(0).userId()).isEqualTo("user-1");
        assertThat(contexts.get(0).traceId()).isEqualTo("trace-1");
        assertThat(A2aRequirementAnalysisDelegator.delegatedTaskId("wf-1"))
                .isEqualTo("a2a-analyze-wf-1");
    }

    @Test
    @DisplayName("对端无既有任务时发起委托并经 GetTask 轮询至完成态，同一流程复用确定性任务标识")
    void pollsUntilCompleted() {
        AtomicInteger sends = new AtomicInteger();
        AtomicInteger polls = new AtomicInteger();
        A2aClient client = new A2aClient() {
            @Override
            public AgentCard discover() {
                return card(true);
            }

            @Override
            public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams,
                                               A2aCallContext context) {
                sends.incrementAndGet();
                return JsonRpcResponse.ok("1", task("working", null));
            }

            @Override
            public JsonRpcResponse getTask(String taskId, A2aCallContext context) {
                assertThat(taskId).isEqualTo("a2a-analyze-wf-1");
                int round = polls.incrementAndGet();
                if (round == 1) {
                    // 委托前的预检：对端没有这个任务
                    return JsonRpcResponse.fail("1", -32602, "任务不存在", "trace-1");
                }
                if (round == 2) {
                    return JsonRpcResponse.ok("1", task("working", null));
                }
                return JsonRpcResponse.ok("1", task("completed", new RequirementAnalysis(
                        "COMPLETED", "分析完成", List.of(), List.of(), taskId)));
            }
        };

        A2aRequirementAnalysisDelegator delegator = new A2aRequirementAnalysisDelegator(
                client, properties(true, 1000));
        assertThat(delegator.analyze(command()).summary()).isEqualTo("分析完成");
        assertThat(sends.get()).isEqualTo(1);
        assertThat(polls.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("对端已有同一任务的完成结果：直接复用产物，不重复发起分析")
    void reusesCompletedTaskWithoutSending() {
        AtomicInteger sends = new AtomicInteger();
        A2aClient client = new A2aClient() {
            @Override
            public AgentCard discover() {
                return card(true);
            }

            @Override
            public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams,
                                               A2aCallContext context) {
                sends.incrementAndGet();
                return JsonRpcResponse.ok("1", task("working", null));
            }

            @Override
            public JsonRpcResponse getTask(String taskId, A2aCallContext context) {
                return JsonRpcResponse.ok("1", task("completed", new RequirementAnalysis(
                        "COMPLETED", "复用上次结论", List.of("风险一"), List.of(), taskId)));
            }
        };

        RequirementAnalysis reused = new A2aRequirementAnalysisDelegator(
                client, properties(true, 1000)).analyze(command());

        assertThat(reused.summary()).isEqualTo("复用上次结论");
        assertThat(reused.risks()).containsExactly("风险一");
        assertThat(sends.get()).isZero();
    }

    @Test
    @DisplayName("需授权与信息不足分开报：写授权被拒时不谎称描述不清")
    void authorizationRequiredIsReportedSeparately() {
        A2aClient authRequired = new A2aClient() {
            @Override
            public AgentCard discover() {
                return card(true);
            }

            @Override
            public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams,
                                               A2aCallContext context) {
                return JsonRpcResponse.ok("1", task(A2aProtocol.TASK_STATE_AUTH_REQUIRED,
                        new RequirementAnalysis(A2aProtocol.ANALYSIS_AUTHORIZATION_REQUIRED,
                                "这项操作会修改数据，需要先授权", List.of(), List.of(), "a2a-analyze-wf-1")));
            }

            @Override
            public JsonRpcResponse getTask(String taskId, A2aCallContext context) {
                return JsonRpcResponse.fail("1", -32602, "任务不存在", "trace-1");
            }
        };
        assertThatThrownBy(() -> new A2aRequirementAnalysisDelegator(
                authRequired, properties(true, 1000)).analyze(command()))
                .isInstanceOf(A2aDelegationException.class)
                .hasMessageContaining("写操作授权")
                .hasMessageNotContaining("信息不足");

        A2aClient needsInput = new A2aClient() {
            @Override
            public AgentCard discover() {
                return card(true);
            }

            @Override
            public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams,
                                               A2aCallContext context) {
                return JsonRpcResponse.ok("1", task("input-required",
                        new RequirementAnalysis(A2aProtocol.ANALYSIS_NEEDS_CLARIFICATION,
                                "还需要确认对账口径", List.of(), List.of(), "a2a-analyze-wf-1")));
            }

            @Override
            public JsonRpcResponse getTask(String taskId, A2aCallContext context) {
                return JsonRpcResponse.fail("1", -32602, "任务不存在", "trace-1");
            }
        };
        assertThatThrownBy(() -> new A2aRequirementAnalysisDelegator(
                needsInput, properties(true, 1000)).analyze(command()))
                .isInstanceOf(A2aDelegationException.class)
                .hasMessageContaining("信息不足")
                .hasMessageNotContaining("授权");
    }

    @Test
    @DisplayName("AgentCard 不可达、缺技能、产物非法与超时均返回可读中文且保留任务标识")
    void failuresAreReadableAndCarryTaskId() {
        A2aClient unreachable = new A2aClient() {
            @Override
            public AgentCard discover() {
                throw new IllegalStateException("Connection timed out");
            }

            @Override
            public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams,
                                               A2aCallContext context) {
                return JsonRpcResponse.fail("1", -32603, "unused", "trace");
            }

            @Override
            public JsonRpcResponse getTask(String taskId, A2aCallContext context) {
                return JsonRpcResponse.fail("1", -32603, "unused", "trace");
            }
        };
        assertThatThrownBy(() -> new A2aRequirementAnalysisDelegator(
                unreachable, properties(true, 1000)).analyze(command()))
                .isInstanceOf(A2aDelegationException.class)
                .hasMessageContaining("暂不可用")
                .hasMessageNotContaining("Exception")
                .extracting(e -> ((A2aDelegationException) e).taskId())
                .isEqualTo("a2a-analyze-wf-1");

        A2aClient noSkill = new A2aClient() {
            @Override
            public AgentCard discover() {
                return card(false);
            }

            @Override
            public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams,
                                               A2aCallContext context) {
                return JsonRpcResponse.fail("1", -32603, "unused", "trace");
            }

            @Override
            public JsonRpcResponse getTask(String taskId, A2aCallContext context) {
                return JsonRpcResponse.fail("1", -32603, "unused", "trace");
            }
        };
        assertThatThrownBy(() -> new A2aRequirementAnalysisDelegator(
                noSkill, properties(true, 1000)).analyze(command()))
                .isInstanceOf(A2aDelegationException.class)
                .hasMessageContaining("不支持需求分析能力");

        A2aClient badArtifact = new A2aClient() {
            @Override
            public AgentCard discover() {
                return card(true);
            }

            @Override
            public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams,
                                               A2aCallContext context) {
                return JsonRpcResponse.ok("1", task("completed", null));
            }

            @Override
            public JsonRpcResponse getTask(String taskId, A2aCallContext context) {
                return JsonRpcResponse.fail("1", -32603, "unused", "trace");
            }
        };
        assertThatThrownBy(() -> new A2aRequirementAnalysisDelegator(
                badArtifact, properties(true, 1000)).analyze(command()))
                .isInstanceOf(A2aDelegationException.class)
                .hasMessageContaining("产物暂不可用");

        A2aClient neverCompletes = new A2aClient() {
            @Override
            public AgentCard discover() {
                return card(true);
            }

            @Override
            public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams,
                                               A2aCallContext context) {
                return JsonRpcResponse.ok("1", task("working", null));
            }

            @Override
            public JsonRpcResponse getTask(String taskId, A2aCallContext context) {
                return JsonRpcResponse.ok("1", task("working", null));
            }
        };
        assertThatThrownBy(() -> new A2aRequirementAnalysisDelegator(
                neverCompletes, properties(true, 30)).analyze(command()))
                .isInstanceOf(A2aDelegationException.class)
                .hasMessageContaining("暂未返回");
    }

    @Test
    @DisplayName("委托开关关闭时返回空，流程回退本地只读实现")
    void disabledDelegatorReturnsNull() {
        A2aClient client = new A2aClient() {
            @Override
            public AgentCard discover() {
                throw new AssertionError("关闭时不应发现 AgentCard");
            }

            @Override
            public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams,
                                               A2aCallContext context) {
                throw new AssertionError("关闭时不应发起委托");
            }

            @Override
            public JsonRpcResponse getTask(String taskId, A2aCallContext context) {
                throw new AssertionError("关闭时不应轮询");
            }
        };
        assertThat(new A2aRequirementAnalysisDelegator(
                client, properties(false, 1000)).analyze(command())).isNull();
    }
}

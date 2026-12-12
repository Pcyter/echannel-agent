package com.nxch.agent.app.p3;

import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.RiskLevel;
import com.nxch.agent.core.runtime.TaskPackage;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class WorkerAgentTest {

    private static ToolContext context(String sessionId) {
        return new ToolContext("tester", "nxch", List.of("operator"),
                "local", sessionId, "task-1", "trace-1");
    }

    private static TaskPackage packageWithRounds(Integer maxRounds) {
        TaskPackage.Acceptance acceptance = maxRounds == null
                ? null
                : new TaskPackage.Acceptance(maxRounds, false, false);
        return new TaskPackage("pkg-1", "排查登录失败",
                List.of(new TaskPackage.WorkerSpec("log-analyst", List.of())),
                acceptance, null);
    }

    @Test
    void maxRoundsShouldComeFromTaskPackage() {
        AtomicReference<AgentRequest> captured = new AtomicReference<>();
        AgentRuntime stub = (request, ctx) -> {
            captured.set(request);
            return AgentReply.degraded("task-1", "stub", "test");
        };
        WorkerAgent worker = new WorkerAgent(stub);
        TaskPackage pkg = packageWithRounds(3);

        worker.execute(pkg.workers().get(0), context("s1"), pkg);

        assertThat(captured.get().maxRounds()).isEqualTo(3);
    }

    @Test
    void missingAcceptanceShouldFallBackToDefaultRounds() {
        AtomicReference<AgentRequest> captured = new AtomicReference<>();
        AgentRuntime stub = (request, ctx) -> {
            captured.set(request);
            return AgentReply.degraded("task-1", "stub", "test");
        };
        WorkerAgent worker = new WorkerAgent(stub);
        TaskPackage pkg = packageWithRounds(null);

        worker.execute(pkg.workers().get(0), context("s1"), pkg);

        assertThat(captured.get().maxRounds()).isEqualTo(AgentRequest.DEFAULT_MAX_ROUNDS);
    }

    @Test
    void evidenceConfidenceAndActionsShouldPassThrough() {
        Evidence evidence = new Evidence("app.log", 42, "2026-12-12T10:00:00Z",
                "connection pool exhausted", true);
        Action action = new Action("扩容连接池", RiskLevel.MEDIUM, true);
        AgentRuntime stub = (request, ctx) -> new AgentReply(
                "task-1", "根因：连接池耗尽", List.of(evidence), Confidence.HIGH,
                List.of(action), new com.nxch.agent.core.runtime.Usage(10, 20, 5, "mock"),
                false, null);
        WorkerAgent worker = new WorkerAgent(stub);
        TaskPackage pkg = packageWithRounds(2);

        WorkerResult result = worker.execute(pkg.workers().get(0), context("s1"), pkg);

        assertThat(result.evidence()).containsExactly(evidence);
        assertThat(result.confidence()).isEqualTo(Confidence.HIGH);
        assertThat(result.actions()).containsExactly(action);
        assertThat(result.degraded()).isFalse();
        assertThat(result.text()).contains("连接池耗尽");
    }
}

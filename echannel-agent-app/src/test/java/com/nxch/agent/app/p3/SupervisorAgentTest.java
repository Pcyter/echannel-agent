package com.nxch.agent.app.p3;

import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.TaskPackage;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class SupervisorAgentTest {

    private static ToolContext context() {
        return new ToolContext("tester", "nxch", List.of("operator"),
                "local", "pkg-1", "task-1", "trace-1");
    }

    private static AgentRuntime stubRuntime(boolean degraded) {
        return (request, ctx) -> degraded
                ? AgentReply.degraded("task-1", "通道不可用", "stub degrade")
                : new AgentReply("task-1", "根因：连接池耗尽", List.of(), null, List.of(),
                null, false, null);
    }

    private static TaskPackage packageWithWorkers(int workerCount) {
        List<TaskPackage.WorkerSpec> workers = IntStream.rangeClosed(1, workerCount)
                .mapToObj(i -> new TaskPackage.WorkerSpec("worker-" + i, List.of()))
                .toList();
        return new TaskPackage("pkg-1", "排查登录失败", workers,
                new TaskPackage.Acceptance(2, false, false),
                new TaskPackage.Expected(List.of("连接池耗尽"), List.of(), List.of()));
    }

    @Test
    void fanoutShouldBeCappedAtThree() {
        SupervisorAgent supervisor = new SupervisorAgent(
                new WorkerAgent(stubRuntime(false)), new TaskEvaluator());

        SupervisorResult result = supervisor.execute(packageWithWorkers(5), context());

        assertThat(result.workers()).hasSize(3);
        assertThat(result.degraded()).isFalse();
    }

    @Test
    void anyWorkerDegradedShouldMarkWholePackageDegraded() {
        SupervisorAgent supervisor = new SupervisorAgent(
                new WorkerAgent(stubRuntime(true)), new TaskEvaluator());

        SupervisorResult result = supervisor.execute(packageWithWorkers(2), context());

        assertThat(result.degraded()).isTrue();
        assertThat(result.workers()).allMatch(WorkerResult::degraded);
    }

    @Test
    void summaryShouldContainEvaluationLine() {
        SupervisorAgent supervisor = new SupervisorAgent(
                new WorkerAgent(stubRuntime(false)), new TaskEvaluator());

        SupervisorResult result = supervisor.execute(packageWithWorkers(1), context());

        assertThat(result.summary()).contains("判分").contains("score=");
        assertThat(result.evaluation()).isNotNull();
        assertThat(result.evaluation().passed()).isTrue();
    }
}

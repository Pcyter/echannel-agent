package com.nxch.agent.app.p3;

import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.TaskPackage;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TaskRunnerTest {

    private final TaskRunner taskRunner = new TaskRunner(
            new SupervisorAgent(new WorkerAgent((request, ctx) ->
                    AgentReply.degraded("task-1", "stub", "test")), new TaskEvaluator()));

    private static ToolContext context() {
        return new ToolContext("tester", "nxch", List.of("operator"),
                "local", "pkg-1", "task-1", "trace-1");
    }

    @Test
    void blankPackageIdShouldBeRejected() {
        TaskPackage pkg = new TaskPackage(" ", "goal",
                List.of(new TaskPackage.WorkerSpec("r", List.of())), null, null);
        assertThatThrownBy(() -> taskRunner.run(pkg, context()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("packageId");
    }

    @Test
    void blankGoalShouldBeRejected() {
        TaskPackage pkg = new TaskPackage("pkg-1", "",
                List.of(new TaskPackage.WorkerSpec("r", List.of())), null, null);
        assertThatThrownBy(() -> taskRunner.run(pkg, context()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("goal");
    }

    @Test
    void emptyWorkersShouldBeRejected() {
        TaskPackage pkg = new TaskPackage("pkg-1", "goal", List.of(), null, null);
        assertThatThrownBy(() -> taskRunner.run(pkg, context()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("子 Agent");
    }
}

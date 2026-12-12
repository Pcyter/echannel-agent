package com.nxch.agent.app.p3;

import com.nxch.agent.core.runtime.TaskPackage;
import com.nxch.agent.core.tool.ToolContext;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 编排 Agent。同进程扇出，先不引入 A2A 协议；
 * 任一子 Agent 降级即整体标记降级，由上层决定是否回退单 Agent。
 */
@Component
public class SupervisorAgent {

    private static final int MAX_FANOUT = 3;

    private final WorkerAgent workerAgent;
    private final TaskEvaluator taskEvaluator;

    public SupervisorAgent(WorkerAgent workerAgent, TaskEvaluator taskEvaluator) {
        this.workerAgent = workerAgent;
        this.taskEvaluator = taskEvaluator;
    }

    public SupervisorResult execute(TaskPackage taskPackage, ToolContext context) {
        List<TaskPackage.WorkerSpec> workers = taskPackage.workers();
        if (workers.size() > MAX_FANOUT) {
            workers = workers.subList(0, MAX_FANOUT);
        }

        List<WorkerResult> results = workers.stream()
                .map(spec -> workerAgent.execute(spec, context, taskPackage))
                .toList();

        boolean degraded = results.stream().anyMatch(WorkerResult::degraded);
        EvaluationResult evaluation = taskEvaluator.evaluate(taskPackage, results);
        String summary = buildSummary(taskPackage, results, degraded, evaluation);
        return new SupervisorResult(taskPackage.packageId(), summary, results, degraded, evaluation);
    }

    private static String buildSummary(TaskPackage taskPackage,
                                       List<WorkerResult> results,
                                       boolean degraded,
                                       EvaluationResult evaluation) {
        StringBuilder sb = new StringBuilder();
        sb.append("任务包 ").append(taskPackage.packageId())
                .append(" 执行完成，子 Agent ").append(results.size()).append(" 个");
        if (degraded) {
            sb.append("，存在降级");
        }
        sb.append("。\n");
        for (WorkerResult result : results) {
            sb.append("- ").append(result.role()).append(": ")
                    .append(result.degraded() ? "[降级] " : "")
                    .append(excerpt(result.text())).append('\n');
        }
        sb.append("判分: score=").append(evaluation.score())
                .append(" passed=").append(evaluation.passed())
                .append(" hits=").append(evaluation.hits().size())
                .append(" misses=").append(evaluation.misses().size()).append('\n');
        for (String miss : evaluation.misses()) {
            sb.append("  - miss: ").append(miss).append('\n');
        }
        return sb.toString();
    }

    private static String excerpt(String text) {
        if (text == null) {
            return "";
        }
        String singleLine = text.replace('\n', ' ');
        return singleLine.length() <= 120 ? singleLine : singleLine.substring(0, 120) + "...";
    }
}

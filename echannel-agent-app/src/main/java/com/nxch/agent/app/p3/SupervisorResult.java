package com.nxch.agent.app.p3;

import java.util.List;

public record SupervisorResult(
        String packageId,
        String summary,
        List<WorkerResult> workers,
        boolean degraded,
        EvaluationResult evaluation
) {

    public SupervisorResult {
        workers = workers == null ? List.of() : List.copyOf(workers);
    }

    /** 兼容旧构造：未判分。 */
    public SupervisorResult(String packageId, String summary,
                            List<WorkerResult> workers, boolean degraded) {
        this(packageId, summary, workers, degraded, null);
    }
}

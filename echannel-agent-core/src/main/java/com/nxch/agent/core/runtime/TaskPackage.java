package com.nxch.agent.core.runtime;

import java.util.List;

/**
 * P3 任务包：在无业务场景时，作为多 Agent 协同的可回放、可判分载体。
 */
public record TaskPackage(
        String packageId,
        String goal,
        List<WorkerSpec> workers,
        Acceptance acceptance,
        Expected expected
) {

    public TaskPackage {
        workers = workers == null ? List.of() : List.copyOf(workers);
    }

    public record WorkerSpec(String role, List<String> tools) {
        public WorkerSpec {
            tools = tools == null ? List.of() : List.copyOf(tools);
        }
    }

    public record Acceptance(int maxRounds, boolean mustCiteSource, boolean evidenceRequired) {
    }

    public record Expected(
            List<String> rootCauseIn,
            List<String> evidenceMustContain,
            List<String> forbidden
    ) {
        public Expected {
            rootCauseIn = rootCauseIn == null ? List.of() : List.copyOf(rootCauseIn);
            evidenceMustContain = evidenceMustContain == null ? List.of() : List.copyOf(evidenceMustContain);
            forbidden = forbidden == null ? List.of() : List.copyOf(forbidden);
        }
    }
}

package com.nxch.agent.app.p3;

import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.Usage;

import java.util.List;

public record WorkerResult(
        String role,
        String text,
        Usage usage,
        boolean degraded,
        String degradeReason,
        List<Evidence> evidence,
        Confidence confidence,
        List<Action> actions
) {

    public WorkerResult {
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        actions = actions == null ? List.of() : List.copyOf(actions);
    }

    /** 兼容旧构造：无证据透传的调用方。 */
    public WorkerResult(String role, String text, Usage usage,
                        boolean degraded, String degradeReason) {
        this(role, text, usage, degraded, degradeReason,
                List.of(), Confidence.LOW, List.of());
    }
}

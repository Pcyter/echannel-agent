package com.nxch.agent.app.web;

import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.Usage;

import java.util.List;

public record ChatResponse(
        String sessionId,
        String taskId,
        String text,
        List<Evidence> evidence,
        Confidence confidence,
        List<Action> actions,
        Usage usage,
        boolean degraded,
        String degradeReason
) {
}

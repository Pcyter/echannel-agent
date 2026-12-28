package com.nxch.agent.core.model;

public record ModelResponse(
        String content,
        int promptTokens,
        int completionTokens,
        String model,
        boolean degraded,
        String degradeReason
) {

    public static ModelResponse ok(String content, int promptTokens, int completionTokens, String model) {
        return new ModelResponse(content, promptTokens, completionTokens, model, false, null);
    }

    public static ModelResponse degraded(String content, String model, String reason) {
        return new ModelResponse(content, 0, 0, model, true, reason);
    }
}

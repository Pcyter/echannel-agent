package com.nxch.agent.core.runtime;

/**
 * 单次推理的资源用量，用于成本核算与限流。
 */
public record Usage(
        int promptTokens,
        int completionTokens,
        long latencyMs,
        String model
) {

    public static Usage unavailable() {
        return new Usage(0, 0, 0, "n/a");
    }
}

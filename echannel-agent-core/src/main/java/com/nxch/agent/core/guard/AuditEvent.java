package com.nxch.agent.core.guard;

import java.time.Instant;

/**
 * 审计事件。只记录哈希与元数据，禁止记录原文。
 */
public record AuditEvent(
        String traceId,
        String taskId,
        String userId,
        String action,
        String tool,
        String inputHash,
        String outputHash,
        String dataClass,
        String decision,
        String model,
        int promptTokens,
        int completionTokens,
        long latencyMs,
        Instant ts
) {
}

package com.nxch.agent.core.guard;

/**
 * 出网守门结论。allow 为 false 时 payload 必为 null。
 */
public record GateDecision(
        boolean allow,
        String reason,
        String contentHash,
        MaskedPayload payload
) {

    public static GateDecision allow(MaskedPayload payload, String contentHash) {
        return new GateDecision(true, "ok", contentHash, payload);
    }

    public static GateDecision reject(String reason, String contentHash) {
        return new GateDecision(false, reason, contentHash, null);
    }
}

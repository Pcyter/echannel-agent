package com.nxch.agent.core.runtime;

/**
 * Agent 给出的动作建议。needsApproval 为 true 的动作必须经审批才可执行。
 */
public record Action(
        String description,
        RiskLevel risk,
        boolean needsApproval
) {
}

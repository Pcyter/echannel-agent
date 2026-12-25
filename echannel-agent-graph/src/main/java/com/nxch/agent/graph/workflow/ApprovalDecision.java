package com.nxch.agent.graph.workflow;

import java.util.Locale;

/**
 * 人工对审批意见的决策。
 */
public enum ApprovalDecision {

    /** 批准：按生成的审批意见落库。 */
    APPROVE,
    /** 修改：按人工修改后的意见落库。 */
    MODIFY,
    /** 驳回：不写入需求，流程终止。 */
    REJECT;

    /** 宽容解析：忽略大小写与空白，无法识别时返回 {@code null}。 */
    public static ApprovalDecision parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (ApprovalDecision decision : values()) {
            if (decision.name().equals(normalized)) {
                return decision;
            }
        }
        return null;
    }
}

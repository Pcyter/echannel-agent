package com.nxch.agent.app.dto;

import com.nxch.agent.core.approval.ApprovalState;
import com.nxch.agent.core.runtime.RiskLevel;

/**
 * 管理端审批接口的前后端交互类型（原内嵌于 AdminController，本次归位到 dto 包）。
 */
public final class AdminDtos {

    private AdminDtos() {
    }

    public record ApprovalSubmitRequest(String taskId, String action, RiskLevel risk) {
    }

    public record ApprovalDecideRequest(ApprovalState state, String decidedBy, String comment) {
    }
}

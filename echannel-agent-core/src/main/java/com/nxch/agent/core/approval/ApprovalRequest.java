package com.nxch.agent.core.approval;

import com.nxch.agent.core.runtime.RiskLevel;

import java.time.Instant;

/**
 * 审批单。写操作必须先经此处，超时默认拒绝。
 */
public class ApprovalRequest {

    private final String id;
    private final String taskId;
    private final String traceId;
    private final String requester;
    private final String action;
    private final RiskLevel risk;
    private final Instant createdAt;
    private final Instant expireAt;

    private ApprovalState state;
    private Instant decidedAt;
    private String decidedBy;
    private String comment;

    public ApprovalRequest(String id, String taskId, String traceId, String requester,
                           String action, RiskLevel risk, Instant createdAt, Instant expireAt) {
        this.id = id;
        this.taskId = taskId;
        this.traceId = traceId;
        this.requester = requester;
        this.action = action;
        this.risk = risk;
        this.createdAt = createdAt;
        this.expireAt = expireAt;
        this.state = ApprovalState.PENDING;
    }

    public void decide(ApprovalState decision, String decidedBy, String comment, Instant now) {
        if (state != ApprovalState.PENDING) {
            throw new IllegalStateException("审批单已终结: " + state);
        }
        if (decision != ApprovalState.APPROVED && decision != ApprovalState.REJECTED) {
            throw new IllegalArgumentException("非法审批结论: " + decision);
        }
        this.state = decision;
        this.decidedBy = decidedBy;
        this.comment = comment;
        this.decidedAt = now;
    }

    public void expire(Instant now) {
        if (state == ApprovalState.PENDING) {
            this.state = ApprovalState.EXPIRED;
            this.decidedAt = now;
            this.comment = "超过审批时限，默认拒绝";
        }
    }

    public boolean isExpired(Instant now) {
        return state == ApprovalState.PENDING && now.isAfter(expireAt);
    }

    public String getId() {
        return id;
    }

    public String getTaskId() {
        return taskId;
    }

    public String getTraceId() {
        return traceId;
    }

    public String getRequester() {
        return requester;
    }

    public String getAction() {
        return action;
    }

    public RiskLevel getRisk() {
        return risk;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpireAt() {
        return expireAt;
    }

    public ApprovalState getState() {
        return state;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public String getDecidedBy() {
        return decidedBy;
    }

    public String getComment() {
        return comment;
    }
}

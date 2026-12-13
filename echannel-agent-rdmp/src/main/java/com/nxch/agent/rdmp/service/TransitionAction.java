package com.nxch.agent.rdmp.service;

import java.util.Set;

/**
 * 流转动作（技术设计 §5.1，8 个）。表驱动：from 集合 + to + 约束（ADR-20261213-07）。
 */
public enum TransitionAction {

    SUBMIT_REVIEW("submit_review", Set.of("DRAFT"), "REVIEWING", false, false),
    APPROVE("approve", Set.of("REVIEWING"), "SCHEDULED", true, false),
    REJECT("reject", Set.of("REVIEWING"), "REJECTED", true, false),
    REWORK("rework", Set.of("REJECTED"), "DRAFT", false, false),
    START_DEV("start_dev", Set.of("SCHEDULED"), "DEVELOPING", false, false),
    ACCEPT("accept", Set.of("DEVELOPING"), "ACCEPTED", false, true),
    CLOSE("close", Set.of("ACCEPTED"), "CLOSED", false, false),
    /** cancel：任一非终态均可（特判，from 集合不枚举）。 */
    CANCEL("cancel", Set.of(), "CANCELLED", false, false);

    /** 终态（不可再流转，1002）。 */
    public static final Set<String> TERMINAL = Set.of("CLOSED", "CANCELLED");

    private final String code;
    private final Set<String> fromStatuses;
    private final String toStatus;
    private final boolean reviewerOnly;
    private final boolean writesAcceptDate;

    TransitionAction(String code, Set<String> fromStatuses, String toStatus,
                     boolean reviewerOnly, boolean writesAcceptDate) {
        this.code = code;
        this.fromStatuses = fromStatuses;
        this.toStatus = toStatus;
        this.reviewerOnly = reviewerOnly;
        this.writesAcceptDate = writesAcceptDate;
    }

    public static TransitionAction of(String code) {
        for (TransitionAction a : values()) {
            if (a.code.equalsIgnoreCase(code)) {
                return a;
            }
        }
        return null;
    }

    public String toStatus() {
        return toStatus;
    }

    public boolean reviewerOnly() {
        return reviewerOnly;
    }

    public boolean writesAcceptDate() {
        return writesAcceptDate;
    }

    /** 起始状态是否合法。 */
    public boolean allowsFrom(String status) {
        if (this == CANCEL) {
            return !TERMINAL.contains(status);
        }
        return fromStatuses.contains(status);
    }
}

package com.nxch.agent.rdmp;

import com.nxch.agent.rdmp.service.TransitionAction;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 状态机表驱动单测（§5.1 全转移 + 终态 + 约束标记）。 */
class TransitionActionTest {

    @Test
    void 主链五步起始与目标() {
        assertThat(TransitionAction.SUBMIT_REVIEW.allowsFrom("DRAFT")).isTrue();
        assertThat(TransitionAction.SUBMIT_REVIEW.toStatus()).isEqualTo("REVIEWING");
        assertThat(TransitionAction.APPROVE.allowsFrom("REVIEWING")).isTrue();
        assertThat(TransitionAction.APPROVE.toStatus()).isEqualTo("SCHEDULED");
        assertThat(TransitionAction.START_DEV.allowsFrom("SCHEDULED")).isTrue();
        assertThat(TransitionAction.START_DEV.toStatus()).isEqualTo("DEVELOPING");
        assertThat(TransitionAction.ACCEPT.allowsFrom("DEVELOPING")).isTrue();
        assertThat(TransitionAction.ACCEPT.toStatus()).isEqualTo("ACCEPTED");
        assertThat(TransitionAction.CLOSE.allowsFrom("ACCEPTED")).isTrue();
        assertThat(TransitionAction.CLOSE.toStatus()).isEqualTo("CLOSED");
    }

    @Test
    void 打回支线() {
        assertThat(TransitionAction.REJECT.allowsFrom("REVIEWING")).isTrue();
        assertThat(TransitionAction.REJECT.toStatus()).isEqualTo("REJECTED");
        assertThat(TransitionAction.REWORK.allowsFrom("REJECTED")).isTrue();
        assertThat(TransitionAction.REWORK.toStatus()).isEqualTo("DRAFT");
        assertThat(TransitionAction.REWORK.allowsFrom("REVIEWING")).isFalse();
    }

    @Test
    void cancel覆盖全部非终态且仅非终态() {
        for (String s : new String[]{"DRAFT", "REVIEWING", "SCHEDULED", "DEVELOPING", "ACCEPTED", "REJECTED"}) {
            assertThat(TransitionAction.CANCEL.allowsFrom(s)).as("cancel from " + s).isTrue();
        }
        assertThat(TransitionAction.CANCEL.allowsFrom("CLOSED")).isFalse();
        assertThat(TransitionAction.CANCEL.allowsFrom("CANCELLED")).isFalse();
        assertThat(TransitionAction.CANCEL.toStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void 终态集合与非法示例() {
        assertThat(TransitionAction.TERMINAL).containsExactlyInAnyOrder("CLOSED", "CANCELLED");
        assertThat(TransitionAction.ACCEPT.allowsFrom("DRAFT")).isFalse();
        assertThat(TransitionAction.SUBMIT_REVIEW.allowsFrom("CLOSED")).isFalse();
    }

    @Test
    void 审批约束与写日期标记() {
        assertThat(TransitionAction.APPROVE.reviewerOnly()).isTrue();
        assertThat(TransitionAction.REJECT.reviewerOnly()).isTrue();
        assertThat(TransitionAction.SUBMIT_REVIEW.reviewerOnly()).isFalse();
        assertThat(TransitionAction.ACCEPT.writesAcceptDate()).isTrue();
        assertThat(TransitionAction.CLOSE.writesAcceptDate()).isFalse();
    }

    @Test
    void 动作解析大小写不敏感且未知为空() {
        assertThat(TransitionAction.of("submit_review")).isEqualTo(TransitionAction.SUBMIT_REVIEW);
        assertThat(TransitionAction.of("APPROVE")).isEqualTo(TransitionAction.APPROVE);
        assertThat(TransitionAction.of("nope")).isNull();
    }
}

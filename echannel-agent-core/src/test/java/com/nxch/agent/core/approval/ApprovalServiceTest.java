package com.nxch.agent.core.approval;

import com.nxch.agent.core.runtime.RiskLevel;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApprovalServiceTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-11T00:00:00Z"));
    private final ApprovalService service = new ApprovalService(clock, Duration.ofMinutes(10));

    @Test
    void submitCreatesPendingRequest() {
        ApprovalRequest request = service.submit("task-1", "trace-1", "alice",
                "重启连接池", RiskLevel.MEDIUM);
        assertThat(request.getState()).isEqualTo(ApprovalState.PENDING);
        assertThat(service.pending()).hasSize(1);
    }

    @Test
    void approveTransitionsState() {
        ApprovalRequest request = service.submit("task-1", "trace-1", "alice",
                "重启连接池", RiskLevel.MEDIUM);
        service.decide(request.getId(), ApprovalState.APPROVED, "bob", "同意");
        assertThat(service.require(request.getId()).getState()).isEqualTo(ApprovalState.APPROVED);
        assertThat(service.pending()).isEmpty();
    }

    @Test
    void expiredRequestDefaultsToRejected() {
        ApprovalRequest request = service.submit("task-1", "trace-1", "alice",
                "重启连接池", RiskLevel.MEDIUM);
        clock.plus(Duration.ofMinutes(11));
        assertThat(service.require(request.getId()).getState()).isEqualTo(ApprovalState.EXPIRED);
        assertThatThrownBy(() -> service.decide(request.getId(), ApprovalState.APPROVED, "bob", "迟到的同意"))
                .isInstanceOf(IllegalStateException.class);
    }

    static class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant instant) {
            this.instant = instant;
        }

        void plus(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}

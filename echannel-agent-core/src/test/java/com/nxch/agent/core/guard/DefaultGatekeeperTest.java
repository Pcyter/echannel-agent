package com.nxch.agent.core.guard;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DefaultGatekeeperTest {

    private final DefaultDataClassifier classifier = new DefaultDataClassifier("L1");
    private final DefaultMasker masker = new DefaultMasker();
    private final DefaultGatekeeper gatekeeper = new DefaultGatekeeper(classifier, masker, 128);

    @Test
    void blocksLevelTwo() {
        GateDecision decision = gatekeeper.inspect(
                "secret_key=abcdefghijklmnopqrstuvwxyz012345");
        assertThat(decision.allow()).isFalse();
        assertThat(decision.reason()).contains("L2");
        assertThat(decision.payload()).isNull();
    }

    @Test
    void blocksOversizedPayload() {
        GateDecision decision = gatekeeper.inspect("x".repeat(500));
        assertThat(decision.allow()).isFalse();
        assertThat(decision.reason()).contains("上限");
    }

    @Test
    void allowsMaskedPayload() {
        GateDecision decision = gatekeeper.inspect("手机号 13812345678 登录失败");
        assertThat(decision.allow()).isTrue();
        assertThat(decision.payload().content()).contains("138****5678");
        assertThat(decision.contentHash()).isNotBlank();
    }
}

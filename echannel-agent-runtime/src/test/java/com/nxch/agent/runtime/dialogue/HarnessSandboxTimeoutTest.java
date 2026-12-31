package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.runtime.config.AgentProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 任务 5.1：沙箱实例超时预算收敛到单轮有界超时。 */
class HarnessSandboxTimeoutTest {

    private AgentScopeDialogueRuntime runtime(AgentProperties properties) {
        return new AgentScopeDialogueRuntime((messages, options) -> null,
                new ToolRegistry(List.of()), new InMemorySessionStore(120), properties);
    }

    private AgentProperties props(String mode, boolean sandboxEnabled, int sandboxTimeoutSeconds) {
        AgentProperties base = AgentProperties.defaults();
        AgentProperties.Harness h = base.harness();
        return new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                base.dialogue(), base.decomposition(),
                new AgentProperties.Harness(mode, h.workspace(), h.planModeEnabled(),
                        h.taskListEnabled(), h.compactionTriggerMessages(), h.compactionKeepMessages(),
                        h.toolResultEvictionChars(), h.sandboxImage(), h.sandboxIsolationScope(),
                        sandboxTimeoutSeconds, h.stateKeyPrefix(), h.snapshotKeyPrefix(),
                        h.executionGuardKeyPrefix(), sandboxEnabled, h.memoryHooksEnabled(), false));
    }

    @Test
    void defaultSandboxBudgetDoesNotShrinkDialogueTimeout() {
        assertThat(runtime(props("harness", true, 300)).effectiveTurnTimeout())
                .isEqualTo(Duration.ofSeconds(180));
    }

    @Test
    void shorterSandboxBudgetBoundsTheTurn() {
        assertThat(runtime(props("harness", true, 45)).effectiveTurnTimeout())
                .isEqualTo(Duration.ofSeconds(45));
    }

    @Test
    void legacyOrDisabledSandboxIgnoresSandboxBudget() {
        assertThat(runtime(props("legacy", true, 10)).effectiveTurnTimeout())
                .isEqualTo(Duration.ofSeconds(180));
        assertThat(runtime(props("harness", false, 10)).effectiveTurnTimeout())
                .isEqualTo(Duration.ofSeconds(180));
    }
}

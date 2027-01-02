package com.nxch.agent.core.model;

import com.nxch.agent.core.guard.AuditEvent;
import com.nxch.agent.core.guard.DefaultDataClassifier;
import com.nxch.agent.core.guard.DefaultGatekeeper;
import com.nxch.agent.core.guard.DefaultMasker;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 路由入口的有界降级、流式不重发与审计通道记录。 */
class RoutingModelGatewayTest {

    private static final DefaultGatekeeper GATE = new DefaultGatekeeper(
            new DefaultDataClassifier("L1"), new DefaultMasker(), 32768);

    private static RoutingSnapshot snapshot(Map<String, RawModelGateway> rawChannels,
                                            List<AuditEvent> audits) {
        Map<String, GuardedModelGateway> guarded = new java.util.LinkedHashMap<>();
        rawChannels.forEach((id, raw) -> guarded.put(id,
                new GuardedModelGateway(raw, GATE, audits == null ? event -> { } : audits::add)));
        return new RoutingSnapshot(guarded, Map.of(), "", "", "primary", "fallback");
    }

    private static final class StubRaw implements RawModelGateway {
        private final String id;
        private final boolean fail;
        private final boolean streamEmitsBeforeFailure;
        private final AtomicInteger calls = new AtomicInteger();
        private final List<AuditEvent> audits = new ArrayList<>();

        private StubRaw(String id, boolean fail, boolean streamEmitsBeforeFailure) {
            this.id = id;
            this.fail = fail;
            this.streamEmitsBeforeFailure = streamEmitsBeforeFailure;
        }

        @Override
        public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
            calls.incrementAndGet();
            if (fail) {
                throw new ModelInvocationException(id, id + " 超时", null);
            }
            return ModelResponse.ok(id + "-answer", 2, 3, id);
        }

        @Override
        public ModelResponse streamChat(List<ModelMessage> messages, ModelOptions options, Consumer<String> onDelta) {
            if (streamEmitsBeforeFailure && onDelta != null) {
                onDelta.accept("部分正文");
            }
            return chat(messages, options);
        }

        @Override
        public String provider() {
            return id;
        }
    }

    @Test
    void primaryFailureFallsBackOnceAndRecordsActualChannel() {
        StubRaw primary = new StubRaw("primary", true, false);
        StubRaw fallback = new StubRaw("fallback", false, false);
        List<AuditEvent> audits = new ArrayList<>();
        ModelRegistry registry = new ModelRegistry(
                new ModelConfigStore("unused.json"), GATE, audits::add,
                ModelRegistry.RoutingDefaults.of()) {
            @Override
            public RoutingSnapshot snapshot() {
                return RoutingModelGatewayTest.snapshot(Map.of("primary", primary, "fallback", fallback), audits);
            }
        };
        RoutingModelGateway gateway = new RoutingModelGateway(registry, new RuleBasedModelRouter());

        ModelResponse response = gateway.chat(List.of(ModelMessage.user("你好")), ModelOptions.defaults());

        assertThat(response.content()).isEqualTo("fallback-answer");
        assertThat(primary.calls.get()).isEqualTo(1);
        assertThat(fallback.calls.get()).isEqualTo(1);
        assertThat(audits).extracting(AuditEvent::model).contains("primary", "fallback");
    }

    @Test
    void bothCandidatesFailStopsAfterTwoCalls() {
        StubRaw primary = new StubRaw("primary", true, false);
        StubRaw fallback = new StubRaw("fallback", true, false);
        ModelRegistry registry = registryFor(primary, fallback);
        RoutingModelGateway gateway = new RoutingModelGateway(registry, new RuleBasedModelRouter());

        assertThatThrownBy(() -> gateway.chat(List.of(ModelMessage.user("你好")), ModelOptions.defaults()))
                .isInstanceOf(ModelInvocationException.class);
        assertThat(primary.calls.get()).isEqualTo(1);
        assertThat(fallback.calls.get()).isEqualTo(1);
    }

    @Test
    void streamingDoesNotSwitchChannelAfterFirstDelta() {
        StubRaw primary = new StubRaw("primary", true, true);
        StubRaw fallback = new StubRaw("fallback", false, false);
        RoutingModelGateway gateway = new RoutingModelGateway(registryFor(primary, fallback),
                new RuleBasedModelRouter());
        List<String> deltas = new ArrayList<>();

        assertThatThrownBy(() -> gateway.streamChat(List.of(ModelMessage.user("你好")),
                ModelOptions.defaults(), deltas::add))
                .isInstanceOf(ModelInvocationException.class);
        assertThat(deltas).containsExactly("部分正文");
        assertThat(fallback.calls.get()).isZero();
    }

    @Test
    void guardDenialDoesNotTriggerFallback() {
        StubRaw fallback = new StubRaw("fallback", false, false);
        DefaultGatekeeper strict = new DefaultGatekeeper(new DefaultDataClassifier("L1"),
                new DefaultMasker(), 8);
        Map<String, GuardedModelGateway> channels = Map.of(
                "primary", new GuardedModelGateway(new StubRaw("primary", false, false), strict, event -> { }),
                "fallback", new GuardedModelGateway(fallback, strict, event -> { }));
        ModelRegistry registry = new ModelRegistry(new ModelConfigStore("unused.json"), strict, event -> { },
                ModelRegistry.RoutingDefaults.of()) {
            @Override
            public RoutingSnapshot snapshot() {
                return new RoutingSnapshot(channels, Map.of(), "", "", "primary", "fallback");
            }
        };
        RoutingModelGateway gateway = new RoutingModelGateway(registry, new RuleBasedModelRouter());

        assertThatThrownBy(() -> gateway.chat(List.of(ModelMessage.user("x".repeat(100))), ModelOptions.defaults()))
                .isInstanceOf(ModelAccessDeniedException.class);
        assertThat(fallback.calls.get()).isZero();
    }

    private static ModelRegistry registryFor(StubRaw primary, StubRaw fallback) {
        return new ModelRegistry(new ModelConfigStore("unused.json"), GATE, event -> { },
                ModelRegistry.RoutingDefaults.of()) {
            @Override
            public RoutingSnapshot snapshot() {
                return RoutingModelGatewayTest.snapshot(Map.of("primary", primary, "fallback", fallback), null);
            }
        };
    }
}

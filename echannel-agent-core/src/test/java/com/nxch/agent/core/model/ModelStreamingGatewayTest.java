package com.nxch.agent.core.model;

import com.nxch.agent.core.guard.AuditEvent;
import com.nxch.agent.core.guard.AuditLogger;
import com.nxch.agent.core.guard.DataClass;
import com.nxch.agent.core.guard.GateDecision;
import com.nxch.agent.core.guard.Gatekeeper;
import com.nxch.agent.core.guard.MaskedPayload;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 模型层流式回调：默认回退、守门委托与 Mock 分片。 */
class ModelStreamingGatewayTest {

    private static final List<ModelMessage> MESSAGES = List.of(new ModelMessage("user", "帮我查一下需求"));

    @Test
    void defaultStreamChatFallsBackToChatAndEmitsOnce() {
        List<String> deltas = new ArrayList<>();
        ModelGateway gateway = (messages, options) -> ModelResponse.ok("完整回答", 1, 2, "mock");

        ModelResponse response = gateway.streamChat(MESSAGES, ModelOptions.defaults(), deltas::add);

        assertThat(deltas).containsExactly("完整回答");
        assertThat(response.content()).isEqualTo("完整回答");
    }

    @Test
    void mockStreamChatEmitsMultipleChunksMatchingFinalContent() {
        MockRawModelGateway mock = new MockRawModelGateway();
        List<String> deltas = new ArrayList<>();

        ModelResponse response = mock.streamChat(MESSAGES, ModelOptions.defaults(), deltas::add);

        assertThat(deltas.size()).isGreaterThan(1);
        assertThat(String.join("", deltas)).isEqualTo(response.content());
        assertThat(response.content()).contains("[MOCK]");
    }

    @Test
    void guardedStreamChatMasksInputForwardsDeltasAndAuditsOnce() {
        List<String> deltas = new ArrayList<>();
        List<String> delegateSaw = new ArrayList<>();
        List<AuditEvent> audits = new ArrayList<>();
        RawModelGateway raw = rawGateway(delegateSaw, "a", "b");
        Gatekeeper gatekeeper = text -> GateDecision.allow(new MaskedPayload("已脱敏", DataClass.L1, List.of()), "hash");
        AuditLogger auditLogger = audits::add;
        GuardedModelGateway guarded = new GuardedModelGateway(raw, gatekeeper, auditLogger);

        ModelResponse response = guarded.streamChat(MESSAGES, ModelOptions.defaults(), deltas::add);

        assertThat(delegateSaw).containsExactly("已脱敏");
        assertThat(deltas).containsExactly("a", "b");
        assertThat(response.content()).isEqualTo("ab");
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).decision()).isEqualTo("ALLOW");
    }

    @Test
    void guardedStreamChatRejectsBeforeCallingDelegate() {
        List<String> delegateSaw = new ArrayList<>();
        List<AuditEvent> audits = new ArrayList<>();
        RawModelGateway raw = rawGateway(delegateSaw, "x");
        Gatekeeper gatekeeper = text -> GateDecision.reject("含密钥", "hash");
        AuditLogger auditLogger = audits::add;
        GuardedModelGateway guarded = new GuardedModelGateway(raw, gatekeeper, auditLogger);

        assertThatThrownBy(() -> guarded.streamChat(MESSAGES, ModelOptions.defaults(), text -> { }))
                .isInstanceOf(ModelAccessDeniedException.class);
        assertThat(delegateSaw).isEmpty();
        assertThat(audits).extracting(AuditEvent::decision).containsExactly("REJECT");
    }

    private static RawModelGateway rawGateway(List<String> delegateSaw, String... deltas) {
        return new RawModelGateway() {
            @Override
            public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
                throw new AssertionError("流式路径不应回退同步 chat");
            }

            @Override
            public ModelResponse streamChat(List<ModelMessage> messages, ModelOptions options,
                                            Consumer<String> onDelta) {
                messages.forEach(message -> delegateSaw.add(message.content()));
                StringBuilder all = new StringBuilder();
                for (String delta : deltas) {
                    all.append(delta);
                    if (onDelta != null) {
                        onDelta.accept(delta);
                    }
                }
                return ModelResponse.ok(all.toString(), 1, 2, "stub");
            }

            @Override
            public String provider() {
                return "stub";
            }
        };
    }
}

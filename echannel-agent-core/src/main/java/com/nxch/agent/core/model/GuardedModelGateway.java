package com.nxch.agent.core.model;

import com.nxch.agent.core.guard.GateDecision;
import com.nxch.agent.core.guard.Gatekeeper;
import com.nxch.agent.core.guard.AuditEvent;
import com.nxch.agent.core.guard.AuditLogger;
import com.nxch.agent.common.trace.TraceContext;
import lombok.RequiredArgsConstructor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 守门装饰器。所有出网内容必须逐条经过 Gatekeeper，无旁路。
 * 任一消息被拒即整体拒绝，不做部分放行。
 */
@RequiredArgsConstructor
public class GuardedModelGateway implements ModelGateway {

    private final RawModelGateway delegate;
    private final Gatekeeper gatekeeper;
    private final AuditLogger auditLogger;

    @Override
    public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
        List<ModelMessage> safeMessages = gate(messages);
        long start = System.currentTimeMillis();
        ModelResponse response;
        try {
            response = delegate.chat(safeMessages, options);
        } catch (RuntimeException e) {
            audit("ERROR", "all", null, null, System.currentTimeMillis() - start);
            throw e;
        }
        audit("ALLOW", "all", null, response, System.currentTimeMillis() - start);
        return response;
    }

    /** 流式调用：入站消息同样逐条守门，输出增量透传，结束后按聚合响应审计一次。 */
    @Override
    public ModelResponse streamChat(List<ModelMessage> messages, ModelOptions options,
                                    Consumer<String> onDelta) {
        List<ModelMessage> safeMessages = gate(messages);
        long start = System.currentTimeMillis();
        ModelResponse response;
        try {
            response = delegate.streamChat(safeMessages, options, onDelta);
        } catch (RuntimeException e) {
            audit("ERROR", "all", null, null, System.currentTimeMillis() - start);
            throw e;
        }
        audit("ALLOW", "all", null, response, System.currentTimeMillis() - start);
        return response;
    }

    /** 逐条守门并脱敏；任一消息被拒即抛出 {@link ModelAccessDeniedException}，不做部分放行。 */
    private List<ModelMessage> gate(List<ModelMessage> messages) {
        List<ModelMessage> safeMessages = new ArrayList<>(messages.size());
        for (ModelMessage message : messages) {
            GateDecision decision = gatekeeper.inspect(message.content());
            if (!decision.allow()) {
                audit("REJECT", message.role(), decision, null, 0);
                throw new ModelAccessDeniedException(decision.reason());
            }
            safeMessages.add(new ModelMessage(message.role(), decision.payload().content()));
        }
        return safeMessages;
    }

    private void audit(String decision, String role, GateDecision gate,
                       ModelResponse response, long latencyMs) {
        auditLogger.record(new AuditEvent(
                TraceContext.traceIdOr("-"),
                TraceContext.taskId().orElse("-"),
                TraceContext.userId().orElse("-"),
                "model.chat:" + role,
                delegate.provider(),
                gate == null ? "-" : gate.contentHash(),
                response == null ? "-" : "resp:" + response.model(),
                gate == null || gate.payload() == null ? "-" : gate.payload().dataClass().name(),
                decision,
                delegate.provider(),
                response == null ? 0 : response.promptTokens(),
                response == null ? 0 : response.completionTokens(),
                latencyMs,
                Instant.now()
        ));
    }
}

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

    /** 通道能力透传：运行时据此决定是否注入图片内容块或降级为纯文本提示。 */
    @Override
    public boolean supportsMultimodal() {
        return delegate.supportsMultimodal();
    }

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
            List<ModelContentBlock> blocks = message.contentBlocks();
            int attachmentBytes = 0;
            for (ModelContentBlock block : blocks) {
                if (block.isImage()) {
                    attachmentBytes += block.value().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                }
            }
            String text = blocks.isEmpty() ? message.content() : combinedText(message);
            GateDecision decision = gatekeeper.inspect(text, attachmentBytes);
            if (!decision.allow()) {
                audit("REJECT", message.role(), decision, null, 0);
                throw new ModelAccessDeniedException(decision.reason());
            }
            String masked = decision.payload().content();
            if (blocks.isEmpty()) {
                safeMessages.add(new ModelMessage(message.role(), masked));
            } else {
                List<ModelContentBlock> safeBlocks = new ArrayList<>();
                if (!masked.isEmpty()) {
                    safeBlocks.add(ModelContentBlock.text(masked));
                }
                for (ModelContentBlock block : blocks) {
                    if (block.isImage()) {
                        safeBlocks.add(block);
                    }
                }
                safeMessages.add(new ModelMessage(message.role(), masked, safeBlocks));
            }
        }
        return safeMessages;
    }

    /** 内容块消息的守门文本：文本块拼接；无文本块时回落到 {@code content}。 */
    private static String combinedText(ModelMessage message) {
        StringBuilder sb = new StringBuilder();
        for (ModelContentBlock block : message.contentBlocks()) {
            if (block.isText() && !block.value().isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append('\n');
                }
                sb.append(block.value());
            }
        }
        if (sb.isEmpty()) {
            return message.content();
        }
        return sb.toString();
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

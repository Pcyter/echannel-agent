package com.nxch.agent.core.model;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 多模型路由入口：每轮固定取一次路由快照，按规则选路并在首选失败时有界降级一次。
 *
 * <p>候选通道均已包 {@link GuardedModelGateway}，守门拒绝（{@link ModelAccessDeniedException}）
 * 不触发降级；流式首个增量已下发后也不再切换通道。</p>
 */
@Slf4j
@RequiredArgsConstructor
public class RoutingModelGateway implements ModelGateway {

    @FunctionalInterface
    private interface ChannelCall {
        ModelResponse invoke(GuardedModelGateway channel, Consumer<String> wrappedDelta);
    }

    private final ModelRegistry registry;
    private final ModelRouter router;

    @Override
    public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
        return execute(messages, (channel, ignored) -> channel.chat(messages, options), null);
    }

    @Override
    public ModelResponse streamChat(List<ModelMessage> messages, ModelOptions options, Consumer<String> onDelta) {
        return execute(messages, (channel, wrapped) -> channel.streamChat(messages, options, wrapped), onDelta);
    }

    @Override
    public boolean supportsMultimodal() {
        return registry.snapshot().channels().values().stream()
                .anyMatch(GuardedModelGateway::supportsMultimodal);
    }

    private ModelResponse execute(List<ModelMessage> messages, ChannelCall call, Consumer<String> onDelta) {
        RoutingSnapshot snapshot = registry.snapshot();
        List<String> candidates = router.candidates(messages, snapshot, ModelRouter.RoutingContext.defaultContext());
        if (candidates.isEmpty()) {
            throw new ModelInvocationException("routing", "没有可用的模型通道，请检查模型接入配置", null);
        }
        AtomicBoolean emitted = new AtomicBoolean(false);
        Consumer<String> wrapped = onDelta == null ? null : delta -> {
            if (delta != null && !delta.isEmpty()) {
                emitted.set(true);
                onDelta.accept(delta);
            }
        };
        RuntimeException lastFailure = null;
        for (int i = 0; i < Math.min(candidates.size(), 2); i++) {
            String id = candidates.get(i);
            GuardedModelGateway channel = snapshot.channel(id);
            if (channel == null) {
                continue;
            }
            try {
                return call.invoke(channel, wrapped);
            } catch (ModelAccessDeniedException e) {
                throw e;
            } catch (RuntimeException e) {
                lastFailure = e;
                log.warn("model.routing.channel.failed candidate={} attempt={} reason={}",
                        id, i + 1, e.getMessage());
                if (emitted.get()) {
                    throw e;
                }
            }
        }
        throw lastFailure == null
                ? new ModelInvocationException("routing", "没有可用的模型通道", null)
                : lastFailure;
    }
}

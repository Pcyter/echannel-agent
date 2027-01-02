package com.nxch.agent.core.model;

import java.util.List;
import java.util.function.Consumer;

/**
 * 未经过守门的原始模型通道。只允许装配层引用，业务代码禁止注入。
 */
public interface RawModelGateway {

    ModelResponse chat(List<ModelMessage> messages, ModelOptions options);

    /**
     * 流式调用：按文本片段回调 {@code onDelta}，返回完整响应。
     * 默认回退为同步 {@link #chat} 并以单段内容回调一次。
     */
    default ModelResponse streamChat(List<ModelMessage> messages, ModelOptions options,
                                     Consumer<String> onDelta) {
        ModelResponse response = chat(messages, options);
        if (onDelta != null && response != null && response.content() != null && !response.content().isEmpty()) {
            onDelta.accept(response.content());
        }
        return response;
    }

    String provider();

    /**
     * 该通道是否支持多模态内容块（如图片 {@code image_url}）。仅 DashScope 按所配模型能力返回 true，
     * 其余通道默认纯文本，收到附件块时由上层降级或由通道丢弃附件块只保留文本。
     */
    default boolean supportsMultimodal() {
        return false;
    }
}

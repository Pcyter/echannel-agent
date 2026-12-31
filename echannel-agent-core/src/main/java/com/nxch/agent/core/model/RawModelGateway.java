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
}

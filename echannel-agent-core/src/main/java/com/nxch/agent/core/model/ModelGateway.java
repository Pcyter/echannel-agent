package com.nxch.agent.core.model;

import java.util.List;
import java.util.function.Consumer;

/**
 * 模型调用端口。业务只依赖该接口，具体厂商与是否脱敏由装配层决定。
 */
public interface ModelGateway {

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

    /** 当前模型通道是否支持多模态内容块（如图片）。默认仅文本。 */
    default boolean supportsMultimodal() {
        return false;
    }
}

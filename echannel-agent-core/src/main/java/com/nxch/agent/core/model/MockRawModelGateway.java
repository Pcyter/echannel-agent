package com.nxch.agent.core.model;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

/**
 * Mock 模型通道。默认启用，保证项目开箱即跑，不依赖任何外部服务。
 * 输出明确标注 MOCK，禁止用于任何验收结论。
 */
@Component
@ConditionalOnProperty(name = "agent.model.provider", havingValue = "mock", matchIfMissing = true)
public class MockRawModelGateway implements RawModelGateway {

    /** 每段字符数：模拟逐段生成，便于本地观察流式效果。 */
    private static final int CHUNK_CHARS = 6;

    @Override
    public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
        String content = buildContent(messages);
        int estimated = Math.max(1, lastLength(messages) / 4);
        return ModelResponse.ok(content, estimated, Math.max(1, content.length() / 4), "mock");
    }

    /** 模拟流式：按固定字符数分段回调，内容与同步 {@link #chat} 一致。 */
    @Override
    public ModelResponse streamChat(List<ModelMessage> messages, ModelOptions options,
                                    Consumer<String> onDelta) {
        String content = buildContent(messages);
        if (onDelta != null) {
            for (int i = 0; i < content.length(); i += CHUNK_CHARS) {
                onDelta.accept(content.substring(i, Math.min(content.length(), i + CHUNK_CHARS)));
            }
        }
        int estimated = Math.max(1, lastLength(messages) / 4);
        return ModelResponse.ok(content, estimated, Math.max(1, content.length() / 4), "mock");
    }

    private static int lastLength(List<ModelMessage> messages) {
        return messages.isEmpty() ? 0 : messages.get(messages.size() - 1).content().length();
    }

    private static String buildContent(List<ModelMessage> messages) {
        String last = messages.isEmpty()
                ? ""
                : messages.get(messages.size() - 1).content();

        return """
                [MOCK] 模型通道为本地模拟，未调用真实大模型。
                收到内容长度：%d 字符。
                请求摘要：%s
                当前时间：%s
                """.formatted(last.length(), excerpt(last, 80), Instant.now());
    }

    @Override
    public String provider() {
        return "mock";
    }

    private static String excerpt(String text, int max) {
        String singleLine = text.replace('\n', ' ').trim();
        return singleLine.length() <= max ? singleLine : singleLine.substring(0, max) + "...";
    }
}

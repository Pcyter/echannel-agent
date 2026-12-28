package com.nxch.agent.core.model;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Mock 模型通道。默认启用，保证项目开箱即跑，不依赖任何外部服务。
 * 输出明确标注 MOCK，禁止用于任何验收结论。
 */
@Component
@ConditionalOnProperty(name = "agent.model.provider", havingValue = "mock", matchIfMissing = true)
public class MockRawModelGateway implements RawModelGateway {

    @Override
    public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
        String last = messages.isEmpty()
                ? ""
                : messages.get(messages.size() - 1).content();

        String content = """
                [MOCK] 模型通道为本地模拟，未调用真实大模型。
                收到内容长度：%d 字符。
                请求摘要：%s
                当前时间：%s
                """.formatted(last.length(), excerpt(last, 80), Instant.now());

        int estimated = Math.max(1, last.length() / 4);
        return ModelResponse.ok(content, estimated, Math.max(1, content.length() / 4), "mock");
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

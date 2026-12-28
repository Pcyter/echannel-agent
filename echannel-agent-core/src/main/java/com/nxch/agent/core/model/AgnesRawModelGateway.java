package com.nxch.agent.core.model;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

/**
 * agnes 通道（Anthropic Messages 协议兼容）。
 *
 * <p>POST {base-url}/messages：鉴权用 {@code x-api-key} 头，system 角色消息上提为顶层
 * {@code system} 字段。仅作为 RawModelGateway，出网内容已由 GuardedModelGateway 脱敏与放行。</p>
 */
@Component
@ConditionalOnProperty(name = "agent.model.provider", havingValue = "agnes")
public class AgnesRawModelGateway extends AnthropicMessagesGateway {

    private final String apiKey;

    public AgnesRawModelGateway(
            @Value("${agent.model.agnes.base-url:https://api.agnes-ai.cn/v1}") String baseUrl,
            @Value("${agent.model.agnes.api-key:}") String apiKey,
            @Value("${agent.model.agnes.model:agnes-3.0-flash}") String model,
            @Value("${agent.model.agnes.anthropic-version:2023-06-01}") String anthropicVersion,
            @Value("${agent.model.agnes.timeout-ms:3000}") long timeoutMs,
            @Value("${agent.model.agnes.read-timeout-ms:60000}") long readTimeoutMs) {
        super(ModelHttpClientPolicy.restClient(baseUrl, timeoutMs, readTimeoutMs), model, anthropicVersion);
        this.apiKey = apiKey;
    }

    @Override
    protected String uri() {
        return "/messages";
    }

    @Override
    protected void applyAuth(HttpHeaders headers) {
        headers.set("x-api-key", apiKey);
    }

    @Override
    protected String missingCredentialMessage() {
        return apiKey == null || apiKey.isBlank() ? "未配置 AGNES_API_KEY" : "";
    }

    @Override
    public String provider() {
        return "agnes";
    }
}

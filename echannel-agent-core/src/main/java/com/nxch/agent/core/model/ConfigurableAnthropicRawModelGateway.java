package com.nxch.agent.core.model;

import org.springframework.http.HttpHeaders;

/**
 * Anthropic Messages 协议的配置化通道：鉴权头风格、严格输出策略与端点形态由条目决定，
 * 使 agnes 与 newland 均可通过配置接入，无需为每家新建子类。
 */
public class ConfigurableAnthropicRawModelGateway extends AnthropicMessagesGateway {

    private final String credential;
    private final String provider;
    private final boolean xApiKeyAuth;
    private final boolean messagesSuffixOnly;
    private final boolean strict;
    private final int retryMaxTokens;
    private final long retryBudgetMs;

    /** 例外：@Value 等价的标量配置与 HTTP 客户端构建由注册表完成。 */
    public ConfigurableAnthropicRawModelGateway(String provider, String baseUrl, String credential,
                                                String model, String authStyle, boolean strictOutput,
                                                long connectTimeoutMs, long readTimeoutMs) {
        super(ModelHttpClientPolicy.restClient(baseUrl, connectTimeoutMs, readTimeoutMs), model, "2023-06-01");
        this.provider = provider;
        this.credential = credential == null ? "" : credential;
        this.xApiKeyAuth = "X_API_KEY".equalsIgnoreCase(authStyle);
        this.messagesSuffixOnly = baseUrl != null && baseUrl.trim().endsWith("/v1");
        this.strict = strictOutput;
        this.retryMaxTokens = 16384;
        this.retryBudgetMs = 90_000L;
    }

    @Override
    protected String uri() {
        return messagesSuffixOnly ? "/messages" : "/v1/messages";
    }

    @Override
    protected void applyAuth(HttpHeaders headers) {
        if (xApiKeyAuth) {
            headers.set("x-api-key", credential);
        } else {
            headers.setBearerAuth(credential);
        }
    }

    @Override
    protected String missingCredentialMessage() {
        return credential.isBlank() ? "未配置 " + provider() + " 的凭证" : "";
    }

    @Override
    protected boolean strictOutput() {
        return strict;
    }

    @Override
    protected int retryMaxTokens(int maxTokens) {
        return strict ? retryMaxTokens : maxTokens;
    }

    @Override
    protected long retryBudgetMs() {
        return strict ? retryBudgetMs : 0L;
    }

    @Override
    public String provider() {
        return provider;
    }
}

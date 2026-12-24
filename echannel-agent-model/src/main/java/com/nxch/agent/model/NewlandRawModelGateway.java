package com.nxch.agent.model;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * 内部模型通道（Anthropic Messages 协议代理，LiteLLM 风格）。
 *
 * <p>POST {base-url}/v1/messages：鉴权用 {@code Authorization: Bearer} 头（AUTH_TOKEN 语义），
 * system 角色消息上提为顶层 {@code system} 字段。内部代理响应可能较慢，读超时可按 API_TIMEOUT_MS 调大。
 * 仅作为 RawModelGateway，出网内容已由 GuardedModelGateway 脱敏与放行。</p>
 *
 * <p>输出完整性：该通道模型必先输出 {@code thinking} 块，{@code max_tokens} 过小时思维链会吃光预算、
 * {@code text} 块为空。因此启用严格输出：截断时用更大上限有界重试一次，仍截断或内容为空则抛
 * {@link ModelOutputIncompleteException}，不再以空串冒充正常回答。</p>
 */
@Component
@ConditionalOnProperty(name = "agent.model.provider", havingValue = "newland")
public class NewlandRawModelGateway extends AnthropicMessagesGateway {

    private static final long CONNECT_TIMEOUT_MS = 10_000L;

    private final String authToken;
    private final int configuredRetryMaxTokens;
    private final long configuredRetryBudgetMs;

    public NewlandRawModelGateway(
            @Value("${agent.model.newland.base-url:}") String baseUrl,
            @Value("${agent.model.newland.auth-token:}") String authToken,
            @Value("${agent.model.newland.model:newland-coding}") String model,
            @Value("${agent.model.newland.anthropic-version:2023-06-01}") String anthropicVersion,
            @Value("${agent.model.newland.timeout-ms:3000000}") long timeoutMs,
            @Value("${agent.model.newland.retry-max-tokens:8192}") int retryMaxTokens,
            @Value("${agent.model.newland.retry-budget-ms:90000}") long retryBudgetMs) {
        super(client(baseUrl, timeoutMs), model, anthropicVersion);
        this.authToken = authToken;
        this.configuredRetryMaxTokens = retryMaxTokens > 0 ? retryMaxTokens : 8192;
        this.configuredRetryBudgetMs = retryBudgetMs > 0 ? retryBudgetMs : 90_000L;
    }

    private static RestClient client(String baseUrl, long timeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(CONNECT_TIMEOUT_MS))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(timeoutMs));
        return RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    @Override
    protected String uri() {
        return "/v1/messages";
    }

    @Override
    protected void applyAuth(HttpHeaders headers) {
        headers.setBearerAuth(authToken);
    }

    @Override
    protected String missingCredentialMessage() {
        return authToken == null || authToken.isBlank() ? "未配置 NEWLAND_AUTH_TOKEN" : "";
    }

    @Override
    protected boolean strictOutput() {
        return true;
    }

    @Override
    protected int retryMaxTokens(int maxTokens) {
        return configuredRetryMaxTokens;
    }

    @Override
    protected long retryBudgetMs() {
        return configuredRetryBudgetMs;
    }

    @Override
    protected int maxTokensFor(ModelOptions options) {
        return options.maxTokens() > 0 ? options.maxTokens() : ModelOptions.defaults().maxTokens();
    }

    @Override
    public String provider() {
        return "newland";
    }
}

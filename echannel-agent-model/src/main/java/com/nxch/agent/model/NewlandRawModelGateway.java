package com.nxch.agent.model;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 内部模型通道（Anthropic Messages 协议代理，LiteLLM 风格）。
 *
 * <p>POST {base-url}/v1/messages：鉴权用 {@code Authorization: Bearer} 头（AUTH_TOKEN 语义）
 * + {@code anthropic-version} 头，system 角色消息上提为顶层 {@code system} 字段，
 * messages 只保留 user/assistant。内部代理响应可能较慢，读超时可按 API_TIMEOUT_MS 调大。
 * 仅作为 RawModelGateway，出网内容已由 GuardedModelGateway 脱敏与放行。</p>
 */
@Component
@ConditionalOnProperty(name = "agent.model.provider", havingValue = "newland")
public class NewlandRawModelGateway implements RawModelGateway {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private static final long CONNECT_TIMEOUT_MS = 10_000L;

    private final RestClient client;
    private final String authToken;
    private final String model;
    private final String anthropicVersion;

    public NewlandRawModelGateway(
            @Value("${agent.model.newland.base-url:http://172.32.153.217:4000}") String baseUrl,
            @Value("${agent.model.newland.auth-token:}") String authToken,
            @Value("${agent.model.newland.model:newland-coding}") String model,
            @Value("${agent.model.newland.anthropic-version:2023-06-01}") String anthropicVersion,
            @Value("${agent.model.newland.timeout-ms:3000000}") long timeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(CONNECT_TIMEOUT_MS))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(timeoutMs));
        this.client = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
        this.authToken = authToken;
        this.model = model;
        this.anthropicVersion = anthropicVersion;
    }

    @Override
    public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
        if (authToken == null || authToken.isBlank()) {
            throw new ModelInvocationException(provider(), "未配置 NEWLAND_AUTH_TOKEN", null);
        }

        String system = messages.stream()
                .filter(m -> "system".equals(m.role()))
                .map(ModelMessage::content)
                .collect(Collectors.joining("\n"));
        List<Map<String, String>> conversation = messages.stream()
                .filter(m -> "user".equals(m.role()) || "assistant".equals(m.role()))
                .map(m -> Map.of("role", m.role(), "content", m.content()))
                .toList();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("max_tokens", options.maxTokens());
        body.put("temperature", options.temperature());
        if (!system.isBlank()) {
            body.put("system", system);
        }
        body.put("messages", conversation);

        try {
            Map<String, Object> response = client.post()
                    .uri("/v1/messages")
                    .headers(h -> {
                        h.setBearerAuth(authToken);
                        h.set("anthropic-version", anthropicVersion);
                    })
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(MAP_TYPE);

            String content = extractContent(response);
            int promptTokens = extractUsage(response, "input_tokens");
            int completionTokens = extractUsage(response, "output_tokens");
            return ModelResponse.ok(content, promptTokens, completionTokens, model);
        } catch (ModelInvocationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ModelInvocationException(provider(), "newland 调用失败: " + e.getMessage(), e);
        }
    }

    private static String extractContent(Map<String, Object> response) {
        if (response == null) {
            return "";
        }
        Object blocks = response.get("content");
        if (!(blocks instanceof List<?> list)) {
            return "";
        }
        return list.stream()
                .filter(block -> block instanceof Map<?, ?>)
                .map(block -> (Map<?, ?>) block)
                .filter(block -> "text".equals(block.get("type")))
                .map(block -> block.get("text"))
                .filter(text -> text != null && !text.toString().isBlank())
                .map(Object::toString)
                .collect(Collectors.joining("\n"));
    }

    private static int extractUsage(Map<String, Object> response, String key) {
        if (response == null) {
            return 0;
        }
        Object usage = response.get("usage");
        if (!(usage instanceof Map<?, ?> map)) {
            return 0;
        }
        Object value = map.get(key);
        return value instanceof Number number ? number.intValue() : 0;
    }

    @Override
    public String provider() {
        return "newland";
    }
}

package com.nxch.agent.model;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * agnes 通道（Anthropic Messages 协议兼容）。
 *
 * <p>POST {base-url}/messages：鉴权用 {@code x-api-key} 头 + {@code anthropic-version} 头，
 * system 角色消息上提为顶层 {@code system} 字段，messages 只保留 user/assistant。
 * 仅作为 RawModelGateway，出网内容已由 GuardedModelGateway 脱敏与放行。</p>
 */
@Component
@ConditionalOnProperty(name = "agent.model.provider", havingValue = "agnes")
public class AgnesRawModelGateway implements RawModelGateway {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient client;
    private final String apiKey;
    private final String model;
    private final String anthropicVersion;

    public AgnesRawModelGateway(
            @Value("${agent.model.agnes.base-url:https://api.agnes-ai.cn/v1}") String baseUrl,
            @Value("${agent.model.agnes.api-key:}") String apiKey,
            @Value("${agent.model.agnes.model:agnes-3.0-flash}") String model,
            @Value("${agent.model.agnes.anthropic-version:2023-06-01}") String anthropicVersion) {
        this.client = RestClient.builder().baseUrl(baseUrl).build();
        this.apiKey = apiKey;
        this.model = model;
        this.anthropicVersion = anthropicVersion;
    }

    @Override
    public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new ModelInvocationException(provider(), "未配置 AGNES_API_KEY", null);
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
                    .uri("/messages")
                    .headers(h -> {
                        h.set("x-api-key", apiKey);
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
            throw new ModelInvocationException(provider(), "agnes 调用失败: " + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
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
        return "agnes";
    }
}

package com.nxch.agent.core.model;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ollama 本地通道。用于 L2 数据与主通道故障时的降级。
 */
@Component
@ConditionalOnProperty(name = "agent.model.provider", havingValue = "ollama")
public class OllamaRawModelGateway implements RawModelGateway {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient client;
    private final String model;

    public OllamaRawModelGateway(
            @Value("${agent.model.ollama.base-url:http://localhost:11434}") String baseUrl,
            @Value("${agent.model.ollama.model:qwen2.5:7b}") String model,
            @Value("${agent.model.ollama.timeout-ms:3000}") long timeoutMs,
            @Value("${agent.model.ollama.read-timeout-ms:60000}") long readTimeoutMs) {
        this.client = ModelHttpClientPolicy.restClient(baseUrl, timeoutMs, readTimeoutMs);
        this.model = model;
    }

    @Override
    public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", false);
        body.put("messages", messages.stream()
                .map(m -> Map.of("role", m.role(), "content", m.plainText()))
                .toList());
        body.put("options", Map.of("temperature", options.temperature(), "num_predict", options.maxTokens()));

        try {
            Map<String, Object> response = client.post()
                    .uri("/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(MAP_TYPE);

            String content = "";
            int promptTokens = 0;
            int completionTokens = 0;
            if (response != null) {
                Object message = response.get("message");
                if (message instanceof Map<?, ?> msg && msg.get("content") != null) {
                    content = msg.get("content").toString();
                }
                promptTokens = intOf(response.get("prompt_eval_count"));
                completionTokens = intOf(response.get("eval_count"));
            }
            return ModelResponse.ok(content, promptTokens, completionTokens, model);
        } catch (RuntimeException e) {
            throw new ModelInvocationException(provider(), "Ollama 调用失败: " + e.getMessage(), e);
        }
    }

    private static int intOf(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    @Override
    public String provider() {
        return "ollama";
    }
}

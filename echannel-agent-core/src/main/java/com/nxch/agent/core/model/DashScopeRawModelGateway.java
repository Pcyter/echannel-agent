package com.nxch.agent.core.model;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * DashScope（OpenAI 兼容模式）通道。仅作为 RawModelGateway，
 * 出网内容已由 GuardedModelGateway 脱敏与放行。
 */
@Component
@ConditionalOnProperty(name = "agent.model.provider", havingValue = "dashscope")
public class DashScopeRawModelGateway implements RawModelGateway {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient client;
    private final String apiKey;
    private final String model;

    public DashScopeRawModelGateway(
            @Value("${agent.model.dashscope.base-url:https://dashscope.aliyuncs.com/compatible-mode/v1}") String baseUrl,
            @Value("${agent.model.dashscope.api-key:}") String apiKey,
            @Value("${agent.model.dashscope.model:qwen-plus}") String model,
            @Value("${agent.model.dashscope.timeout-ms:3000}") long timeoutMs,
            @Value("${agent.model.dashscope.read-timeout-ms:60000}") long readTimeoutMs) {
        this.client = ModelHttpClientPolicy.restClient(baseUrl, timeoutMs, readTimeoutMs);
        this.apiKey = apiKey;
        this.model = model;
    }

    @Override
    public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new ModelInvocationException(provider(), "未配置 DASHSCOPE_API_KEY", null);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", messages.stream()
                .map(DashScopeRawModelGateway::toRequestBodyMessage)
                .toList());
        body.put("max_tokens", options.maxTokens());
        body.put("temperature", options.temperature());

        try {
            Map<String, Object> response = client.post()
                    .uri("/chat/completions")
                    .headers(h -> h.setBearerAuth(apiKey))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(MAP_TYPE);

            String content = extractContent(response);
            int promptTokens = extractUsage(response, "prompt_tokens");
            int completionTokens = extractUsage(response, "completion_tokens");
            return ModelResponse.ok(content, promptTokens, completionTokens, model);
        } catch (ModelInvocationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ModelInvocationException(provider(), "DashScope 调用失败: " + e.getMessage(), e);
        }
    }

    /**
     * 单条消息序列化：纯文本消息维持字符串 content；携带内容块时按 OpenAI 兼容的 content 数组输出
     * （{@code text} 与 {@code image_url} 块）。纯文本路径与既有行为完全一致。
     */
    private static Map<String, Object> toRequestBodyMessage(ModelMessage m) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", m.role());
        if (m.hasContentBlocks()) {
            List<Map<String, Object>> parts = new ArrayList<>();
            for (ModelContentBlock block : m.contentBlocks()) {
                if (block.isText()) {
                    parts.add(Map.of("type", "text", "text", block.value()));
                } else if (block.isImage()) {
                    parts.add(Map.of("type", "image_url", "image_url", Map.of("url", block.value())));
                }
            }
            message.put("content", parts);
        } else {
            message.put("content", m.content());
        }
        return message;
    }

    @Override
    public boolean supportsMultimodal() {
        String lower = model == null ? "" : model.toLowerCase(Locale.ROOT);
        return lower.contains("vl") || lower.contains("omni") || lower.contains("vision")
                || lower.contains("gpt-4o") || lower.contains("gpt-4.1") || lower.contains("agnes");
    }

    @SuppressWarnings("unchecked")
    private static String extractContent(Map<String, Object> response) {
        if (response == null) {
            return "";
        }
        Object choices = response.get("choices");
        if (!(choices instanceof List<?> list) || list.isEmpty()) {
            return "";
        }
        Object first = list.get(0);
        if (!(first instanceof Map<?, ?> choice)) {
            return "";
        }
        Object message = choice.get("message");
        if (!(message instanceof Map<?, ?> msg)) {
            return "";
        }
        Object content = msg.get("content");
        return content == null ? "" : content.toString();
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
        return "dashscope";
    }
}

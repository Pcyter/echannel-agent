package com.nxch.agent.core.model;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * OpenAI 兼容 {@code /chat/completions} 通用通道。
 *
 * <p>同一适配器按配置承接智谱 GLM、DashScope、Kimi、MiniMax、DeepSeek 及 vLLM/LiteLLM 代理等，
 * 新增同协议模型只需增改配置条目，无需新增后端适配类。仅作为 RawModelGateway，
 * 出网内容已由 GuardedModelGateway 脱敏与放行；鉴权与端点由构造参数逐实例注入。</p>
 */
public class OpenAiCompatibleRawModelGateway implements RawModelGateway {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient client;
    private final String apiKey;
    private final String model;
    private final String provider;
    private final boolean multimodal;

    /**
     * 例外：@Value 标量与 HTTP 客户端构建需在此完成，由装配层（ModelGatewayConfig / ModelRegistry）调用。
     */
    public OpenAiCompatibleRawModelGateway(String provider, String baseUrl, String apiKey, String model,
                                           boolean multimodal, long connectTimeoutMs, long readTimeoutMs) {
        String root = baseUrl == null ? "" : baseUrl.trim();
        if (root.isEmpty()) {
            throw new IllegalArgumentException("模型端点不能为空");
        }
        if (root.endsWith("/chat/completions")) {
            root = root.substring(0, root.length() - "/chat/completions".length());
        }
        while (root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        this.client = ModelHttpClientPolicy.restClient(root, connectTimeoutMs, readTimeoutMs);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null ? "" : model.trim();
        this.provider = provider == null || provider.isBlank() ? "openai-compatible" : provider;
        this.multimodal = multimodal;
    }

    @Override
    public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
        if (apiKey.isEmpty()) {
            throw new ModelInvocationException(provider(), "未配置该模型通道的 API Key", null);
        }
        if (model.isEmpty()) {
            throw new ModelInvocationException(provider(), "未配置该模型通道的模型标识", null);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", messages.stream()
                .map(OpenAiCompatibleRawModelGateway::toRequestBodyMessage)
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
            return ModelResponse.ok(content, extractUsage(response, "prompt_tokens"),
                    extractUsage(response, "completion_tokens"), model);
        } catch (ModelInvocationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ModelInvocationException(provider(), provider() + " 调用失败: " + safeMessage(e), e);
        }
    }

    private static String safeMessage(RuntimeException e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        // 不回显可能包含在异常里的鉴权头或密钥片段
        return message.replaceAll("(?i)bearer\\s+\\S+", "Bearer ***");
    }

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
        return multimodal;
    }

    @Override
    public String provider() {
        return provider;
    }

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

    /** 便于诊断日志输出协议类型而不暴露端点与凭证。 */
    public String protocol() {
        return "openai-compatible";
    }

    /** 是否配置了视觉能力（供测试与注册表校验）。 */
    public boolean isMultimodal() {
        return multimodal;
    }

    /** 规范化基址，便于测试断言。 */
    public static String normalizeBaseUrl(String baseUrl) {
        String root = baseUrl == null ? "" : baseUrl.trim().toLowerCase(Locale.ROOT);
        return root.endsWith("/chat/completions") ? root.substring(0, root.length() - "/chat/completions".length()) : root;
    }
}

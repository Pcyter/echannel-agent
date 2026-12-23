package com.nxch.agent.model;

import com.nxch.agent.core.guard.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 *
 * <p>输出完整性：该通道模型必先输出 {@code thinking} 块，{@code max_tokens} 过小时思维链会吃光预算、
 * {@code text} 块为空。因此这里读 {@code stop_reason}：达到上限判为截断并自动用更大上限重试一次；
 * 重试仍截断或正常结束但内容为空，则抛 {@link ModelOutputIncompleteException}，不再以空串冒充正常回答。</p>
 */
@Component
@ConditionalOnProperty(name = "agent.model.provider", havingValue = "newland")
public class NewlandRawModelGateway implements RawModelGateway {

    private static final Logger log = LoggerFactory.getLogger(NewlandRawModelGateway.class);

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private static final long CONNECT_TIMEOUT_MS = 10_000L;

    /** 达到输出上限的停止原因 */
    private static final String STOP_MAX_TOKENS = "max_tokens";

    private final RestClient client;
    private final String authToken;
    private final String model;
    private final String anthropicVersion;
    private final int retryMaxTokens;
    private final long retryBudgetMs;

    public NewlandRawModelGateway(
            @Value("${agent.model.newland.base-url:http://172.32.150.226:4000}") String baseUrl,
            @Value("${agent.model.newland.auth-token:}") String authToken,
            @Value("${agent.model.newland.model:newland-coding}") String model,
            @Value("${agent.model.newland.anthropic-version:2023-06-01}") String anthropicVersion,
            @Value("${agent.model.newland.timeout-ms:3000000}") long timeoutMs,
            @Value("${agent.model.newland.retry-max-tokens:8192}") int retryMaxTokens,
            @Value("${agent.model.newland.retry-budget-ms:90000}") long retryBudgetMs) {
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
        this.retryMaxTokens = retryMaxTokens > 0 ? retryMaxTokens : 8192;
        this.retryBudgetMs = retryBudgetMs > 0 ? retryBudgetMs : 90_000L;
    }

    @Override
    public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
        if (authToken == null || authToken.isBlank()) {
            throw new ModelInvocationException(provider(), "未配置 NEWLAND_AUTH_TOKEN", null);
        }

        int maxTokens = options.maxTokens() > 0 ? options.maxTokens() : ModelOptions.defaults().maxTokens();
        long startedAt = System.nanoTime();
        Attempt first = call(messages, maxTokens, options.temperature());
        long firstCostMs = (System.nanoTime() - startedAt) / 1_000_000L;
        if (first.truncated() && retryMaxTokens > maxTokens) {
            // 有界重试：首次已耗时超过预算就不再重试，避免整轮超时把「可诊断的截断」变成「通道异常」
            if (firstCostMs > retryBudgetMs) {
                warnIncomplete("截断且重试预算不足 elapsedMs=" + firstCostMs, 1, first);
                throw new ModelOutputIncompleteException(provider(),
                        ModelOutputIncompleteException.Reason.TRUNCATED,
                        first.stopReason(), first.blockTypes(), first.promptTokens(), first.completionTokens());
            }
            warnIncomplete("截断后重试 elapsedMs=" + firstCostMs, 1, first);
            Attempt second = call(messages, retryMaxTokens, options.temperature());
            int inputTokens = first.promptTokens() + second.promptTokens();
            int outputTokens = first.completionTokens() + second.completionTokens();
            if (second.truncated()) {
                warnIncomplete("重试仍截断", 2, second);
                throw new ModelOutputIncompleteException(provider(),
                        ModelOutputIncompleteException.Reason.TRUNCATED,
                        second.stopReason(), second.blockTypes(), inputTokens, outputTokens);
            }
            if (second.content().isBlank()) {
                warnIncomplete("重试后内容为空", 2, second);
                throw new ModelOutputIncompleteException(provider(),
                        ModelOutputIncompleteException.Reason.EMPTY,
                        second.stopReason(), second.blockTypes(), inputTokens, outputTokens);
            }
            return ModelResponse.ok(second.content(), inputTokens, outputTokens, model);
        }
        if (first.truncated()) {
            warnIncomplete("截断且无可放大上限", 1, first);
            throw new ModelOutputIncompleteException(provider(),
                    ModelOutputIncompleteException.Reason.TRUNCATED,
                    first.stopReason(), first.blockTypes(), first.promptTokens(), first.completionTokens());
        }
        if (first.content().isBlank()) {
            warnIncomplete("正常结束但内容为空", 1, first);
            throw new ModelOutputIncompleteException(provider(),
                    ModelOutputIncompleteException.Reason.EMPTY,
                    first.stopReason(), first.blockTypes(), first.promptTokens(), first.completionTokens());
        }
        return ModelResponse.ok(first.content(), first.promptTokens(), first.completionTokens(), model);
    }

    /** 单次调用与响应解析结果。 */
    private record Attempt(String content, String stopReason, List<String> blockTypes,
                           int promptTokens, int completionTokens) {

        boolean truncated() {
            return STOP_MAX_TOKENS.equals(stopReason);
        }
    }

    private Attempt call(List<ModelMessage> messages, int maxTokens, double temperature) {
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
        body.put("max_tokens", maxTokens);
        body.put("temperature", temperature);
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

            return new Attempt(
                    extractContent(response),
                    extractStopReason(response),
                    extractBlockTypes(response),
                    extractUsage(response, "input_tokens"),
                    extractUsage(response, "output_tokens"));
        } catch (ModelInvocationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ModelInvocationException(provider(), "newland 调用失败: " + e.getMessage(), e);
        }
    }

    /** 截断/空内容的诊断日志：只记结构信息，不落用户原文。 */
    private void warnIncomplete(String stage, int attempt, Attempt result) {
        log.warn("模型输出不完整 stage={} provider={} model={} attempt={} stop={} blocks={} in={} out={} traceId={}",
                stage, provider(), model, attempt, result.stopReason(),
                String.join("+", result.blockTypes()), result.promptTokens(), result.completionTokens(),
                TraceContext.traceIdOr("-"));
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

    private static String extractStopReason(Map<String, Object> response) {
        if (response == null) {
            return "";
        }
        Object value = response.get("stop_reason");
        return value == null ? "" : value.toString();
    }

    private static List<String> extractBlockTypes(Map<String, Object> response) {
        if (response == null || !(response.get("content") instanceof List<?> list)) {
            return List.of();
        }
        return list.stream()
                .filter(block -> block instanceof Map<?, ?>)
                .map(block -> ((Map<?, ?>) block).get("type"))
                .filter(type -> type != null)
                .map(Object::toString)
                .toList();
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

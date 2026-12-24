package com.nxch.agent.model;

import com.nxch.agent.core.guard.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Anthropic Messages 协议模板：请求体拼装（system 上提、只留 user/assistant）、响应解析
 * （text 块拼接、usage、stop_reason）与异常包装集中在此；各通道只需给出端点、鉴权与输出策略。
 *
 * <p>输出完整性策略由 {@link #strictOutput()} 决定：严格通道（内部思维链模型）在截断或空内容时
 * 抛 {@link ModelOutputIncompleteException}，并可用更大上限有界重试一次；宽松通道按原样返回。</p>
 */
abstract class AnthropicMessagesGateway implements RawModelGateway {

    private static final Logger log = LoggerFactory.getLogger(AnthropicMessagesGateway.class);

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {
            };

    /** 达到输出上限的停止原因。 */
    private static final String STOP_MAX_TOKENS = "max_tokens";

    protected final RestClient client;
    protected final String model;
    protected final String anthropicVersion;

    protected AnthropicMessagesGateway(RestClient client, String model, String anthropicVersion) {
        this.client = client;
        this.model = model;
        this.anthropicVersion = anthropicVersion;
    }

    /** Messages 端点相对路径。 */
    protected abstract String uri();

    /** 写入鉴权头（Bearer 或 x-api-key），anthropic-version 由模板统一带。 */
    protected abstract void applyAuth(HttpHeaders headers);

    /** 缺失凭据时的提示文案；返回空串表示不做凭据校验。 */
    protected abstract String missingCredentialMessage();

    /** 严格通道：截断/空内容视为输出不完整。 */
    protected boolean strictOutput() {
        return false;
    }

    /** 截断时可放大的重试上限；不大于本次上限表示不具备重试能力。 */
    protected int retryMaxTokens(int maxTokens) {
        return maxTokens;
    }

    /** 首次调用的耗时预算（毫秒），超出则不再重试，避免整轮超时。 */
    protected long retryBudgetMs() {
        return 0L;
    }

    protected int maxTokensFor(ModelOptions options) {
        return options.maxTokens();
    }

    @Override
    public final ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
        String missing = missingCredentialMessage();
        if (!missing.isEmpty()) {
            throw new ModelInvocationException(provider(), missing, null);
        }

        int maxTokens = maxTokensFor(options);
        long startedAt = System.nanoTime();
        Attempt first = call(messages, maxTokens, options.temperature());
        if (!strictOutput()) {
            return ModelResponse.ok(first.content(), first.promptTokens(), first.completionTokens(), model);
        }

        long firstCostMs = (System.nanoTime() - startedAt) / 1_000_000L;
        int retryMaxTokens = retryMaxTokens(maxTokens);
        boolean retryable = first.truncated() && retryMaxTokens > maxTokens;
        if (retryable && firstCostMs <= retryBudgetMs()) {
            warnIncomplete("截断后重试 elapsedMs=" + firstCostMs, 1, first);
            Attempt second = call(messages, retryMaxTokens, options.temperature());
            int inputTokens = first.promptTokens() + second.promptTokens();
            int outputTokens = first.completionTokens() + second.completionTokens();
            if (second.truncated()) {
                throw incomplete("重试仍截断", 2, second, ModelOutputIncompleteException.Reason.TRUNCATED,
                        inputTokens, outputTokens);
            }
            if (second.content().isBlank()) {
                throw incomplete("重试后内容为空", 2, second, ModelOutputIncompleteException.Reason.EMPTY,
                        inputTokens, outputTokens);
            }
            return ModelResponse.ok(second.content(), inputTokens, outputTokens, model);
        }
        if (first.truncated()) {
            String stage = retryable ? "截断且重试预算不足 elapsedMs=" + firstCostMs : "截断且无可放大上限";
            throw incomplete(stage, 1, first, ModelOutputIncompleteException.Reason.TRUNCATED,
                    first.promptTokens(), first.completionTokens());
        }
        if (first.content().isBlank()) {
            throw incomplete("正常结束但内容为空", 1, first, ModelOutputIncompleteException.Reason.EMPTY,
                    first.promptTokens(), first.completionTokens());
        }
        return ModelResponse.ok(first.content(), first.promptTokens(), first.completionTokens(), model);
    }

    /** 单次调用与响应解析结果。 */
    protected record Attempt(String content, String stopReason, List<String> blockTypes,
                             int promptTokens, int completionTokens) {

        boolean truncated() {
            return STOP_MAX_TOKENS.equals(stopReason);
        }
    }

    protected Attempt call(List<ModelMessage> messages, int maxTokens, double temperature) {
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
                    .uri(uri())
                    .headers(h -> {
                        applyAuth(h);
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
            throw new ModelInvocationException(provider(), provider() + " 调用失败: " + e.getMessage(), e);
        }
    }

    private ModelOutputIncompleteException incomplete(String stage, int attempt, Attempt result,
                                                      ModelOutputIncompleteException.Reason reason,
                                                      int inputTokens, int outputTokens) {
        warnIncomplete(stage, attempt, result);
        return new ModelOutputIncompleteException(provider(), reason, result.stopReason(),
                result.blockTypes(), inputTokens, outputTokens);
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
}

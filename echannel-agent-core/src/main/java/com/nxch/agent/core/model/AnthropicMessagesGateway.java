package com.nxch.agent.core.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.common.trace.TraceContext;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Anthropic Messages 协议模板：请求体拼装（system 上提、只留 user/assistant）、响应解析
 * （text 块拼接、usage、stop_reason）与异常包装集中在此；各通道只需给出端点、鉴权与输出策略。
 *
 * <p>输出完整性策略由 {@link #strictOutput()} 决定：严格通道（内部思维链模型）在截断或空内容时
 * 抛 {@link ModelOutputIncompleteException}，并可用更大上限有界重试一次；宽松通道按原样返回。</p>
 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PROTECTED)
abstract class AnthropicMessagesGateway implements RawModelGateway {

    private static final ParameterizedTypeReference<Map<String, Object>> MAP_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 达到输出上限的停止原因。 */
    private static final String STOP_MAX_TOKENS = "max_tokens";

    protected final RestClient client;
    protected final String model;
    protected final String anthropicVersion;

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

    /** 拼装 Messages 请求体：system 上提，只保留 user/assistant 对话。 */
    protected Map<String, Object> requestBody(List<ModelMessage> messages, int maxTokens, double temperature) {
        String system = messages.stream()
                .filter(m -> "system".equals(m.role()))
                .map(ModelMessage::plainText)
                .collect(Collectors.joining("\n"));
        List<Map<String, String>> conversation = messages.stream()
                .filter(m -> "user".equals(m.role()) || "assistant".equals(m.role()))
                .map(m -> Map.of("role", m.role(), "content", m.plainText()))
                .toList();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("max_tokens", maxTokens);
        body.put("temperature", temperature);
        if (!system.isBlank()) {
            body.put("system", system);
        }
        body.put("messages", conversation);
        return body;
    }

    protected Attempt call(List<ModelMessage> messages, int maxTokens, double temperature) {
        Map<String, Object> body = requestBody(messages, maxTokens, temperature);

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

    /**
     * 真流式调用：以 {@code stream:true} 读取 Anthropic SSE 文本增量并逐段回调 {@code onDelta}，
     * 返回完整响应。逐段流出后不再做截断重试；严格通道截断/空内容仍在流结束后抛出
     * {@link ModelOutputIncompleteException} 走既有降级。
     */
    @Override
    public ModelResponse streamChat(List<ModelMessage> messages, ModelOptions options,
                                    Consumer<String> onDelta) {
        String missing = missingCredentialMessage();
        if (!missing.isEmpty()) {
            throw new ModelInvocationException(provider(), missing, null);
        }
        int maxTokens = maxTokensFor(options);
        Map<String, Object> body = requestBody(messages, maxTokens, options.temperature());
        body.put("stream", true);

        StringBuilder content = new StringBuilder();
        int[] usage = new int[2];
        String[] stopReason = {""};
        try {
            client.post()
                    .uri(uri())
                    .headers(h -> {
                        applyAuth(h);
                        h.set("anthropic-version", anthropicVersion);
                    })
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.TEXT_EVENT_STREAM)
                    .body(body)
                    .exchange((request, response) -> {
                        try (BufferedReader reader = new BufferedReader(
                                new InputStreamReader(response.getBody(), StandardCharsets.UTF_8))) {
                            String line;
                            while ((line = reader.readLine()) != null) {
                                if (!line.startsWith("data:")) {
                                    continue;
                                }
                                String payload = line.substring(5).trim();
                                if (payload.isEmpty() || "[DONE]".equals(payload)) {
                                    continue;
                                }
                                consumeStreamEvent(payload, content, usage, stopReason, onDelta);
                            }
                        }
                        return null;
                    });
        } catch (ModelInvocationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ModelInvocationException(provider(), provider() + " 流式调用失败: " + e.getMessage(), e);
        }

        String text = content.toString();
        int inputTokens = usage[0];
        int outputTokens = usage[1];
        if (strictOutput()) {
            List<String> blockTypes = text.isBlank() ? List.of() : List.of("text");
            if (STOP_MAX_TOKENS.equals(stopReason[0])) {
                warnIncomplete("流式输出截断", 1, new Attempt(text, stopReason[0], blockTypes, inputTokens, outputTokens));
                throw new ModelOutputIncompleteException(provider(), ModelOutputIncompleteException.Reason.TRUNCATED,
                        stopReason[0], blockTypes, inputTokens, outputTokens);
            }
            if (text.isBlank()) {
                warnIncomplete("流式输出为空", 1, new Attempt(text, stopReason[0], blockTypes, inputTokens, outputTokens));
                throw new ModelOutputIncompleteException(provider(), ModelOutputIncompleteException.Reason.EMPTY,
                        stopReason[0], blockTypes, inputTokens, outputTokens);
            }
        }
        return ModelResponse.ok(text, inputTokens, outputTokens, model);
    }

    @SuppressWarnings("unchecked")
    private void consumeStreamEvent(String payload, StringBuilder content, int[] usage,
                                    String[] stopReason, Consumer<String> onDelta) {
        Map<String, Object> event;
        try {
            event = MAPPER.readValue(payload, Map.class);
        } catch (Exception ignored) {
            // 非 JSON 事件帧忽略，不影响已流出的文本
            return;
        }
        Object type = event.get("type");
        if ("message_start".equals(type) && event.get("message") instanceof Map<?, ?> message
                && message.get("usage") instanceof Map<?, ?> startUsage) {
            usage[0] = intOf(startUsage.get("input_tokens"));
        } else if ("content_block_delta".equals(type) && event.get("delta") instanceof Map<?, ?> delta
                && "text_delta".equals(delta.get("type"))) {
            appendText(delta.get("text"), content, onDelta);
        } else if ("content_block_start".equals(type) && event.get("content_block") instanceof Map<?, ?> block
                && "text".equals(block.get("type"))) {
            appendText(block.get("text"), content, onDelta);
        } else if ("message_delta".equals(type)) {
            if (event.get("delta") instanceof Map<?, ?> delta && delta.get("stop_reason") != null) {
                stopReason[0] = String.valueOf(delta.get("stop_reason"));
            }
            if (event.get("usage") instanceof Map<?, ?> deltaUsage) {
                usage[1] = intOf(deltaUsage.get("output_tokens"));
            }
        }
    }

    private static void appendText(Object text, StringBuilder content, Consumer<String> onDelta) {
        if (text == null) {
            return;
        }
        String piece = text.toString();
        if (piece.isEmpty()) {
            return;
        }
        content.append(piece);
        if (onDelta != null) {
            onDelta.accept(piece);
        }
    }

    private static int intOf(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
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

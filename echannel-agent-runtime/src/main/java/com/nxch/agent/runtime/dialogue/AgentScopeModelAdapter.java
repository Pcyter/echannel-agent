package com.nxch.agent.runtime.dialogue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.core.model.ModelContentBlock;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelMessage;
import com.nxch.agent.core.model.ModelOptions;
import com.nxch.agent.core.model.ModelResponse;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.Source;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.URLSource;
import io.agentscope.core.model.ChatModelBase;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolSchema;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;

/**
 * 把 AgentScope 的模型请求桥到既有 {@link ModelGateway}。
 *
 * <p>约束（见 design.md D2）：</p>
 * <ul>
 *   <li>只走 {@code GuardedModelGateway}，不使用 AgentScope 自带的 anthropic/dashscope 扩展；</li>
 *   <li>守门（出网检查、脱敏、审计）留在网关层，本类不复制；</li>
 *   <li>既有模型通道输出的是「单对象 JSON」协议，本类把它解释成工具调用或文本回答。</li>
 * </ul>
 */
@Slf4j
public class AgentScopeModelAdapter extends ChatModelBase {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ModelGateway gateway;
    private final String modelName;
    private final int maxTokens;
    /**
     * 装配本轮 agent 时的链路快照。Harness/Reactor 可能把模型调用切到别的线程，
     * ThreadLocal 不会自动跟随；在每次 {@link #doStream} 时恢复，保证守门审计与日志
     * （含压缩器、子 Agent、工作区触发的调用）仍归属原请求。
     */
    private final String traceId;
    private final String taskId;
    private final String userId;
    private int promptTokens;
    private int completionTokens;
    private String lastModel;

    public AgentScopeModelAdapter(ModelGateway gateway, String modelName) {
        this(gateway, modelName, ModelOptions.defaults().maxTokens());
    }

    /**
     * @param maxTokens 单次调用输出上限，由配置（agent.model.max-tokens）决定；思维链通道需更大余量
     */
    public AgentScopeModelAdapter(ModelGateway gateway, String modelName, int maxTokens) {
        this.gateway = gateway;
        this.modelName = modelName == null ? "gateway" : modelName;
        this.maxTokens = maxTokens > 0 ? maxTokens : ModelOptions.defaults().maxTokens();
        this.traceId = com.nxch.agent.common.trace.TraceContext.traceId().orElse(null);
        this.taskId = com.nxch.agent.common.trace.TraceContext.taskId().orElse(null);
        this.userId = com.nxch.agent.common.trace.TraceContext.userId().orElse(null);
        setContextWindowSize(32_000);
    }

    @Override
    protected Flux<ChatResponse> doStream(List<Msg> messages, List<ToolSchema> tools,
                                          GenerateOptions options) {
        List<ModelMessage> modelMessages = toModelMessages(messages, tools);
        ModelOptions modelOptions = new ModelOptions(maxTokens, ModelOptions.defaults().temperature());
        return Flux.create(sink -> {
            Thread worker = Thread.ofVirtual().name("agent-model-stream").start(() -> {
                streamModel(modelMessages, modelOptions, sink);
            });
            sink.onCancel(worker::interrupt);
        });
    }

    /**
     * 真流式执行一次模型调用：后台线程读 {@code gateway.streamChat}，用增量协议解析器提取
     * {@code answer} 正文并逐片发出仅含新增文本的 {@link ChatResponse}；流结束发终帧
     * （已流式输出时终帧不重复携带文本，仅保留 finishReason/usage/metadata）。
     * 工具调用或无法增量解析的输出直接由终帧携带完整内容。
     */
    private void streamModel(List<ModelMessage> modelMessages, ModelOptions modelOptions,
                             reactor.core.publisher.FluxSink<ChatResponse> sink) {
        String previousTrace = com.nxch.agent.common.trace.TraceContext.traceId().orElse(null);
        String previousTask = com.nxch.agent.common.trace.TraceContext.taskId().orElse(null);
        String previousUser = com.nxch.agent.common.trace.TraceContext.userId().orElse(null);
        try {
            if (traceId != null || taskId != null || userId != null) {
                com.nxch.agent.common.trace.TraceContext.set(traceId, taskId, userId);
            }
            ProtocolStreamExtractor extractor = new ProtocolStreamExtractor(delta -> {
                if (!sink.isCancelled()) {
                    sink.next(new ChatResponse(UUID.randomUUID().toString(),
                            List.of(TextBlock.builder().text(delta).build()),
                            new ChatUsage(0, 0, 0.0), Map.of(), null));
                }
            });
            ModelResponse response = gateway.streamChat(modelMessages, modelOptions, extractor::feed);
            extractor.finish();
            if (response != null) {
                promptTokens += response.promptTokens();
                completionTokens += response.completionTokens();
                lastModel = response.model();
            }
            sink.next(finalResponse(response, extractor.emitted()));
            sink.complete();
        } catch (Throwable e) {
            sink.error(e);
        } finally {
            com.nxch.agent.common.trace.TraceContext.set(previousTrace, previousTask, previousUser);
        }
    }

    /** 终帧：已逐片下发正文时不重复携带文本；否则给出完整解析结果（回答全文或工具调用块）。 */
    private ChatResponse finalResponse(ModelResponse response, boolean streamed) {
        ChatResponse parsed = toChatResponse(response);
        if (!streamed) {
            return parsed;
        }
        return new ChatResponse(UUID.randomUUID().toString(), List.of(),
                parsed.getUsage(), parsed.getMetadata(), parsed.getFinishReason());
    }

    /** 本次调用累计消耗（多轮工具循环会累加），供运行时写 usage。 */
    public int promptTokens() {
        return promptTokens;
    }

    public int completionTokens() {
        return completionTokens;
    }

    public String lastModel() {
        return lastModel == null ? modelName : lastModel;
    }

    @Override
    public String getModelName() {
        return modelName;
    }

    /** 把运行时消息与工具 schema 折成既有的 (system + 历史) 消息列表。 */
    List<ModelMessage> toModelMessages(List<Msg> messages, List<ToolSchema> tools) {
        List<ModelMessage> result = new ArrayList<>();
        for (Msg message : messages == null ? List.<Msg>of() : messages) {
            String text = textOf(message);
            List<ModelContentBlock> blocks = contentBlocksOf(message);
            if ((text == null || text.isBlank()) && blocks.isEmpty()) {
                continue;
            }
            result.add(new ModelMessage(roleOf(message), text == null ? "" : text, blocks));
        }
        String toolHint = renderTools(tools);
        if (toolHint != null && !toolHint.isBlank()) {
            // 已有系统提示就并进去，避免同时出现两条 system 被上游通道忽略其中一条
            int firstSystem = firstSystemIndex(result);
            if (firstSystem >= 0) {
                ModelMessage system = result.get(firstSystem);
                result.set(firstSystem, new ModelMessage("system", system.content() + "\n\n" + toolHint));
            } else {
                result.add(0, new ModelMessage("system", toolHint));
            }
        }
        return result;
    }

    /**
     * 把消息中的图片块转成 {@code image_url} 多模态内容块；无图片时返回空列表（保持纯文本路径不变）。
     * 有图片时首个块为文本块（若有文本），其后为图片块。
     */
    private static List<ModelContentBlock> contentBlocksOf(Msg message) {
        List<ContentBlock> content = message.getContent();
        if (content == null || content.isEmpty()) {
            return List.of();
        }
        List<ModelContentBlock> images = new ArrayList<>();
        for (ContentBlock block : content) {
            if (block instanceof ImageBlock imageBlock) {
                String url = imageUrl(imageBlock.getSource());
                if (url != null) {
                    images.add(ModelContentBlock.imageUrl(url));
                }
            }
        }
        if (images.isEmpty()) {
            return List.of();
        }
        List<ModelContentBlock> blocks = new ArrayList<>();
        String text = textOf(message);
        if (text != null && !text.isBlank()) {
            blocks.add(ModelContentBlock.text(text));
        }
        blocks.addAll(images);
        return blocks;
    }

    private static String imageUrl(Source source) {
        if (source instanceof Base64Source base64) {
            String mediaType = base64.getMediaType() == null ? "image/png" : base64.getMediaType();
            return "data:" + mediaType + ";base64," + base64.getData();
        }
        if (source instanceof URLSource url) {
            return url.getUrl();
        }
        return null;
    }

    private static int firstSystemIndex(List<ModelMessage> messages) {
        for (int i = 0; i < messages.size(); i++) {
            if ("system".equals(messages.get(i).role())) {
                return i;
            }
        }
        return -1;
    }

    ChatResponse toChatResponse(ModelResponse response) {
        String content = response == null || response.content() == null ? "" : response.content().trim();
        Map<String, Object> parsed = parse(content);
        if (!parsed.containsKey("tool")) {
            parsed = parseSeedToolCall(content);
        }
        List<ContentBlock> blocks = new ArrayList<>();
        String finishReason = "stop";
        Object tool = parsed.get("tool");
        if (tool instanceof String toolName && !toolName.isBlank()) {
            blocks.add(new ToolUseBlock(UUID.randomUUID().toString(), toolName, argumentsOf(parsed)));
            finishReason = "tool_calls";
        } else {
            String answer = parsed.get("answer") instanceof String a && !a.isBlank() ? a : content;
            blocks.add(TextBlock.builder().text(answer).build());
            if (content.isBlank()) {
                // 其他通道（非 newland）也可能回空串：标记结束原因，便于运行时/日志区分「空回答」与正常结束
                finishReason = "empty";
                log.warn("模型返回空内容 model={} promptTokens={} completionTokens={}",
                        modelName, response == null ? 0 : response.promptTokens(),
                        response == null ? 0 : response.completionTokens());
            }
        }
        int promptTokens = response == null ? 0 : response.promptTokens();
        int completionTokens = response == null ? 0 : response.completionTokens();
        String model = response == null || response.model() == null ? modelName : response.model();
        return new ChatResponse(UUID.randomUUID().toString(), List.copyOf(blocks),
                new ChatUsage(promptTokens, completionTokens, 0.0),
                Map.of("model", model, "degraded", response != null && response.degraded()),
                finishReason);
    }

    private static String renderTools(List<ToolSchema> tools) {
        if (tools == null || tools.isEmpty()) {
            return null;
        }
        StringBuilder hint = new StringBuilder("可用工具：");
        for (ToolSchema tool : tools) {
            hint.append('\n').append("- ").append(tool.getName());
            if (tool.getDescription() != null && !tool.getDescription().isBlank()) {
                hint.append("：").append(tool.getDescription());
            }
            if (tool.getParameters() != null && !tool.getParameters().isEmpty()) {
                hint.append("；参数=").append(toJson(tool.getParameters()));
            }
        }
        hint.append("\n需要调用工具时只输出一个 JSON：{\"tool\":\"工具名\",\"arguments\":{...},")
                .append("\"reason\":\"...\"}；不需要工具时输出 {\"tool\":null,\"answer\":\"面向用户的回答\"}。");
        return hint.toString();
    }

    private static String textOf(Msg message) {
        String text = message.getTextContent();
        if (text != null && !text.isBlank()) {
            return text;
        }
        List<ContentBlock> blocks = message.getContent();
        if (blocks == null || blocks.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (ContentBlock block : blocks) {
            if (block instanceof TextBlock textBlock && textBlock.getText() != null) {
                sb.append(textBlock.getText());
            } else if (block instanceof ToolResultBlock toolResult) {
                // 工具执行结果必须回灌给模型，否则它看不到成功/失败，可能重复发起同一个写操作
                sb.append("工具结果：").append(toolResultText(toolResult));
            }
        }
        return sb.toString();
    }

    private static String toolResultText(ToolResultBlock block) {
        List<ContentBlock> output = block.getOutput();
        if (output == null || output.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (ContentBlock block2 : output) {
            if (block2 instanceof TextBlock textBlock && textBlock.getText() != null) {
                sb.append(textBlock.getText());
            }
        }
        return sb.toString();
    }

    private static String roleOf(Msg message) {
        String role = message.getRole() == null ? "user" : message.getRole().name().toLowerCase();
        return switch (role) {
            case "system" -> "system";
            case "assistant" -> "assistant";
            // 工具结果按 user 回灌：既有模型通道只有 system/user/assistant 三角色
            default -> "user";
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parse(String content) {
        if (content == null || content.isBlank()) {
            return Map.of();
        }
        try {
            Object parsed = MAPPER.readValue(content, Map.class);
            return parsed instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static final Pattern SEED_TOOL_CALL = Pattern.compile(
            "<seed:tool_call>\\s*<function\\s+name=\"([^\"]+)\"[^>]*>(.*?)</function>\\s*</seed:tool_call>",
            Pattern.DOTALL);
    private static final Pattern SEED_PARAMETER = Pattern.compile(
            "<parameter\\s+name=\"([^\"]+)\"[^>]*>(.*?)</parameter>", Pattern.DOTALL);

    /**
     * 兼容 newland 真实通道输出的 {@code <seed:tool_call>} 标签格式；
     * 不识别时返回空 Map，保持 JSON 契约原样，且标签不会泄漏给用户文本。
     */
    static Map<String, Object> parseSeedToolCall(String content) {
        if (content == null || content.isBlank()) {
            return Map.of();
        }
        Matcher call = SEED_TOOL_CALL.matcher(content);
        if (!call.find()) {
            return Map.of();
        }
        String toolName = call.group(1).trim();
        Map<String, Object> arguments = new LinkedHashMap<>();
        Matcher parameter = SEED_PARAMETER.matcher(call.group(2));
        while (parameter.find()) {
            arguments.put(parameter.group(1).trim(), unescapeXml(parameter.group(2).trim()));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tool", toolName);
        result.put("arguments", arguments);
        result.put("answer", content.substring(0, call.start()).trim());
        return result;
    }

    private static String unescapeXml(String value) {
        return value.replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }

    private static Map<String, Object> argumentsOf(Map<String, Object> parsed) {
        Object args = parsed.get("arguments");
        Map<String, Object> result = new LinkedHashMap<>();
        if (args instanceof Map<?, ?> map) {
            map.forEach((key, value) -> result.put(String.valueOf(key), value));
        }
        return result;
    }

    private static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }
}

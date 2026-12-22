package com.nxch.agent.app.rdmp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.model.ModelGateway;
import com.nxch.agent.model.ModelMessage;
import com.nxch.agent.model.ModelOptions;
import com.nxch.agent.model.ModelResponse;
import org.springframework.stereotype.Component;

import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 大模型工具调用规划器：把用户输入连同会话历史交给模型，要求其只输出结构化 JSON 工具调用。
 *
 * <p>模型输出一律视为不可信提案：工具名须已注册，参数须严格匹配 {@link AgentTool#inputType()}，
 * 写操作授权仍由 {@link RequirementDialogueRuntime#authorize} 校验，模型没有绕过白名单的旁路。</p>
 */
@Component
public class LlmToolCallPlanner {

    /**
     * 一次规划结果。保留模型原始响应，供运行时聚合真实的 token 用量。
     */
    public record PlanResult(ToolCallPlan plan, ModelResponse response) {
    }

    /**
     * 工具调用计划。除工具名与参数外，还携带结构化澄清信息，供运行时驱动追问与补全。
     */
    public record ToolCallPlan(
            String tool,
            Map<String, Object> arguments,
            String reason,
            List<String> missingFields,
            Map<String, String> derivedFields,
            String usedContext
    ) {

        public ToolCallPlan {
            arguments = arguments == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
            missingFields = missingFields == null ? List.of() : List.copyOf(missingFields);
            derivedFields = derivedFields == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(derivedFields));
        }

        public ToolCallPlan(String tool, Map<String, Object> arguments, String reason) {
            this(tool, arguments, reason, List.of(), Map.of(), null);
        }

        public static ToolCallPlan none(String reason) {
            return new ToolCallPlan(null, Map.of(), reason);
        }

        public ToolCallPlan withClarification(List<String> missing, Map<String, String> derived, String context) {
            return new ToolCallPlan(tool, arguments, reason, missing, derived, context);
        }
    }

    /** 对话可调用工具集：需求与项目共 6 个，模型只能从该目录选择。 */
    public static final Set<String> DIALOGUE_TOOLS = Collections.unmodifiableSet(new LinkedHashSet<>(List.of(
            "rdmp_requirement_create", "rdmp_requirement_query", "rdmp_requirement_approve",
            "rdmp_project_create", "rdmp_project_query", "rdmp_project_archive")));

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    /**
     * 工具规划调用的输出上限。
     *
     * <p>取 2048 而非 512：带思维链的模型（如 newland-coding）会先输出推理内容，
     * 512 会被推理耗尽导致正文 JSON 被截断（表现为「模型输出的 JSON 对象未闭合」）。</p>
     */
    private static final ModelOptions OPTIONS = new ModelOptions(2048, 0.0);

    private final ModelGateway modelGateway;
    private final ToolRegistry toolRegistry;
    private final ObjectMapper mapper = new ObjectMapper();

    public LlmToolCallPlanner(ModelGateway modelGateway, ToolRegistry toolRegistry) {
        this.modelGateway = modelGateway;
        this.toolRegistry = toolRegistry;
    }

    /** 兼容旧调用方：无历史、无反馈的单轮规划。 */
    public ToolCallPlan plan(String userInput) {
        return planWithUsage(userInput, List.of(), DialogueSlots.empty(), null, 10).plan();
    }

    /**
     * 多轮规划：system + 最近会话历史 + 系统反馈 + 当前用户输入。
     *
     * <p>历史末尾若已包含当前用户输入（控制器先写会话再调用运行时），先移除该条再追加，
     * 避免同一句话被重复送入模型。</p>
     */
    public PlanResult planWithUsage(String userInput,
                                    List<ModelMessage> history,
                                    DialogueSlots slots,
                                    String feedback,
                                    int historyLimit) {
        List<ModelMessage> messages = new ArrayList<>();
        messages.add(ModelMessage.system(systemPrompt(slots)));
        messages.addAll(trimHistory(history, userInput, Math.max(0, historyLimit)));
        if (feedback != null && !feedback.isBlank()) {
            messages.add(ModelMessage.user("【系统反馈】" + feedback));
        }
        messages.add(ModelMessage.user(userInput));
        ModelResponse response = modelGateway.chat(messages, OPTIONS);
        return new PlanResult(parse(response.content()), response);
    }

    private static List<ModelMessage> trimHistory(List<ModelMessage> history, String userInput, int limit) {
        if (history == null || history.isEmpty() || limit == 0) {
            return List.of();
        }
        int from = Math.max(0, history.size() - limit);
        List<ModelMessage> tail = new ArrayList<>(history.subList(from, history.size()));
        if (!tail.isEmpty()) {
            ModelMessage last = tail.get(tail.size() - 1);
            if ("user".equals(last.role()) && userInput.equals(last.content())) {
                tail.remove(tail.size() - 1);
            }
        }
        return List.copyOf(tail);
    }

    /** 工具目录固定为 6 个 RDMP 工具，字段由 ToolRegistry 的 inputType() 生成。 */
    String systemPrompt() {
        return systemPrompt(DialogueSlots.empty());
    }

    private String systemPrompt(DialogueSlots slots) {
        StringBuilder sb = new StringBuilder("""
                你是工具调用规划器。根据用户输入与会话历史，只输出一个合法 JSON 对象，
                不要 Markdown 代码块、不要解释文字、不要输出多个对象。
                JSON 格式：{"tool": "<工具名或 null>", "arguments": {<参数名>: <参数值>},
                           "reason": "<简短原因>", "missing_fields": ["<字段名>"],
                           "used_context": "<本次用到的上下文摘要>"}
                规则：
                1. 若用户没有要求调用下列任何工具，输出 {"tool": null, "reason": "简短原因"}。
                2. tool 必须精确等于下列工具名之一，禁止编造工具名、参数名或枚举值。
                3. arguments 的键必须精确匹配对应工具的入参字段；未知字段会导致调用失败。
                4. 只输出必填参数与用户明确给出的可选参数；未标注必填的参数一律不要输出。
                5. 缺少必填字段时不要编造业务值，输出 {"tool": null, "reason": "缺少必填字段",
                   "missing_fields": ["字段名"], "used_context": "已知信息摘要"}，系统据此定向追问。
                6. 标注【可生成】的字段，仅在用户明确说「你来生成 / 自动生成 / 你定」时，
                   在 arguments 中输出占位值 "__GENERATE__"；系统会在执行前替换为确定性值。
                7. 会话历史中的指代（「之前 / 上面 / 你刚才说的」）须结合历史解析，不得因此判为无意图。
                8. WRITE 工具的会话授权由系统在输出之后校验，你照常输出工具名与参数即可。
                9. 日期字段格式为 yyyy-MM-dd；数字字段输出 JSON 数字或数字字符串。

                可用工具：
                """);
        for (String name : DIALOGUE_TOOLS) {
            AgentTool<?, ?> tool = toolRegistry.require(name);
            sb.append("- ").append(name).append(" [")
                    .append(tool.permission() == Permission.READ_ONLY ? "READ_ONLY" : tool.permission())
                    .append("] ").append(tool.description()).append('\n');
            sb.append("  入参: ").append(fields(tool.inputType())).append('\n');
            appendPolicy(sb, name);
        }
        if (slots != null && !slots.isEmpty()) {
            sb.append("\n已收集槽位（用户后续值优先）：\n");
            slots.fields().forEach((key, value) -> sb.append("- ").append(key).append(" = ")
                    .append(value).append("（来源 ").append(slots.source(key)).append("）\n"));
            if (!slots.missingFields().isEmpty()) {
                sb.append("仍未确认：").append(String.join(", ", slots.missingFields())).append('\n');
            }
        }
        return sb.toString();
    }

    private static void appendPolicy(StringBuilder sb, String tool) {
        for (String field : ToolFieldPolicy.generableFields(tool)) {
            sb.append("  字段策略: ").append(field).append(" = GENERABLE【可生成】\n");
        }
        for (String field : ToolFieldPolicy.requiredUserFields(tool)) {
            sb.append("  字段策略: ").append(field).append(" = REQUIRED_USER【必须由用户提供】\n");
        }
    }

    /**
     * 列出工具入参字段名与类型。
     *
     * <p>必填性不在此处推断：基本类型不等于必填（例如 {@code int page}/{@code int size} 有默认值），
     * 误标会让模型把可选参数当成缺失而拒绝调用。必填与缺省信息由字段策略与工具描述声明。</p>
     */
    private static String fields(Class<?> inputType) {
        if (inputType == null || !inputType.isRecord()) {
            return "无";
        }
        StringBuilder sb = new StringBuilder();
        for (RecordComponent c : inputType.getRecordComponents()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(c.getName()).append(':').append(c.getType().getSimpleName());
        }
        return sb.toString();
    }

    /** 解析模型返回的 JSON；仅接受已注册工具名，未注册工具按 ToolNotAllowedException 处理。 */
    public ToolCallPlan parse(String content) {
        if (content == null || content.isBlank()) {
            throw new ToolException("llm_tool_call", "模型未返回工具调用内容");
        }
        String json = extractJsonObject(content);
        Map<String, Object> root;
        try {
            root = mapper.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException e) {
            throw new ToolException("llm_tool_call", "模型输出不是合法 JSON: " + e.getOriginalMessage());
        }
        Object toolObj = root.get("tool");
        if (toolObj == null || toolObj.toString().isBlank()) {
            Object reason = root.get("reason");
            return ToolCallPlan.none(reason == null ? "模型未选择工具" : reason.toString())
                    .withClarification(parseNames(root.get("missing_fields"), root.get("missingFields")),
                            Map.of(), text(root.get("used_context"), root.get("usedContext")));
        }
        if (!(toolObj instanceof String toolName)) {
            throw new ToolException("llm_tool_call", "模型输出的 tool 字段不是字符串");
        }
        // 防模型幻觉：未注册或非对话目录工具直接拒绝，不进入授权和执行流程
        toolRegistry.require(toolName);
        if (!DIALOGUE_TOOLS.contains(toolName)) {
            throw new ToolNotAllowedException(toolName, "不在对话工具目录内");
        }
        Object argsObj = root.get("arguments");
        Map<String, Object> arguments;
        if (argsObj == null) {
            arguments = Map.of();
        } else if (argsObj instanceof Map<?, ?> map) {
            arguments = castMap(map);
        } else {
            throw new ToolException("llm_tool_call", "模型输出的 arguments 不是 JSON 对象");
        }
        Object reason = root.get("reason");
        return new ToolCallPlan(toolName, arguments, reason == null ? "" : reason.toString(),
                parseNames(root.get("missing_fields"), root.get("missingFields")), Map.of(),
                text(root.get("used_context"), root.get("usedContext")));
    }

    private static String text(Object primary, Object fallback) {
        Object raw = primary == null ? fallback : primary;
        return raw == null ? null : String.valueOf(raw);
    }

    private static List<String> parseNames(Object primary, Object fallback) {
        Object raw = primary == null ? fallback : primary;
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().filter(java.util.Objects::nonNull).map(String::valueOf).toList();
    }

    private static Map<String, Object> castMap(Map<?, ?> map) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            out.put(String.valueOf(e.getKey()), e.getValue());
        }
        return out;
    }

    /** 提取首个平衡的 JSON 对象，容忍模型附带的前后说明文字或代码围栏。 */
    private static String extractJsonObject(String content) {
        int start = content.indexOf('{');
        if (start < 0) {
            throw new ToolException("llm_tool_call", "模型输出中未找到 JSON 对象");
        }
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < content.length(); i++) {
            char c = content.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return content.substring(start, i + 1);
                }
            }
        }
        throw new ToolException("llm_tool_call", "模型输出的 JSON 对象未闭合");
    }

    /** 将模型 JSON 参数严格绑定到工具的强类型 record 入参，未知字段直接拒绝。 */
    public static Object bindInput(AgentTool<?, ?> tool, Map<String, Object> arguments) {
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        Class<?> type = tool.inputType();
        if (type == null || !type.isRecord()) {
            throw new ToolException(tool.name(), "工具入参类型不是 record: " + type);
        }
        RecordComponent[] comps = type.getRecordComponents();
        Set<String> known = new java.util.HashSet<>();
        for (RecordComponent c : comps) {
            known.add(c.getName());
        }
        for (String key : args.keySet()) {
            if (!known.contains(key)) {
                throw new ToolException(tool.name(), "模型输出了未知参数: " + key);
            }
        }
        Object[] values = new Object[comps.length];
        Class<?>[] paramTypes = new Class<?>[comps.length];
        for (int i = 0; i < comps.length; i++) {
            RecordComponent c = comps[i];
            values[i] = coerce(tool.name(), c.getName(), c.getType(), args.get(c.getName()));
            paramTypes[i] = c.getType();
        }
        try {
            Constructor<?> ctor = type.getDeclaredConstructor(paramTypes);
            return ctor.newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new ToolException(tool.name(), "工具入参绑定失败: " + e.getMessage());
        }
    }

    private static Object coerce(String tool, String field, Class<?> type, Object raw) {
        if (raw == null) {
            if (type == int.class) return 0;
            if (type == long.class) return 0L;
            if (type == boolean.class) return false;
            if (type == double.class) return 0d;
            return null;
        }
        if (type == String.class) {
            if (raw instanceof Map<?, ?> || raw instanceof List<?>) {
                throw new ToolException(tool, "参数不是字符串: " + field);
            }
            return String.valueOf(raw);
        }
        if (type == int.class || type == Integer.class) {
            if (raw instanceof Number n) return n.intValue();
            if (raw instanceof String s) {
                try {
                    return Integer.parseInt(s.trim());
                } catch (NumberFormatException e) {
                    throw new ToolException(tool, "参数不是整数: " + field);
                }
            }
            throw new ToolException(tool, "参数不是整数: " + field);
        }
        if (type == long.class || type == Long.class) {
            if (raw instanceof Number n) return n.longValue();
            if (raw instanceof String s) {
                try {
                    return Long.parseLong(s.trim());
                } catch (NumberFormatException e) {
                    throw new ToolException(tool, "参数不是长整数: " + field);
                }
            }
            throw new ToolException(tool, "参数不是长整数: " + field);
        }
        if (type == boolean.class || type == Boolean.class) {
            if (raw instanceof Boolean b) return b;
            if (raw instanceof String s) return Boolean.parseBoolean(s.trim());
            throw new ToolException(tool, "参数不是布尔值: " + field);
        }
        throw new ToolException(tool, "不支持的参数类型: " + field + " (" + type.getSimpleName() + ")");
    }
}

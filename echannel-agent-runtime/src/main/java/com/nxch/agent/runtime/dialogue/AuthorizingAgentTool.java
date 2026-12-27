package com.nxch.agent.runtime.dialogue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.core.tool.ToolResult;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.ToolCallParam;
import reactor.core.publisher.Mono;

import java.lang.reflect.RecordComponent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把既有的强类型工具包装成 AgentScope 工具，并把授权判定收在一处（design.md D4）。
 *
 * <p>默认拒绝：{@link Permission#READ_ONLY} 直接放行；写操作必须在本次请求的
 * {@code allowedTools} 里显式出现，否则抛 {@link ToolNotAllowedException}，
 * 由运行时映射成「需要授权」的降级回复。</p>
 *
 * <p>另外两件事：把每次调用（成功/失败/被拒）记进 {@link ToolRunRecorder}，供文案层使用；
 * 对已经成功执行过的同一「工具+入参」直接返回首次结果，防止 agent 循环里重复写入。</p>
 */
public class AuthorizingAgentTool implements io.agentscope.core.tool.AgentTool { // 与本项目 com.nxch.agent.core.tool.AgentTool 同名，Java 无 import 别名（规约 A1-4 例外）

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AgentTool<Object, Object> delegate;
    private final Set<String> allowedTools;
    private final ToolContext context;
    private final ToolRunRecorder recorder;

    @SuppressWarnings("unchecked")
    public AuthorizingAgentTool(AgentTool<?, ?> delegate, Set<String> allowedTools, ToolContext context) {
        this(delegate, allowedTools, context, new ToolRunRecorder());
    }

    @SuppressWarnings("unchecked")
    public AuthorizingAgentTool(AgentTool<?, ?> delegate, Set<String> allowedTools, ToolContext context,
                                ToolRunRecorder recorder) {
        this.delegate = (AgentTool<Object, Object>) delegate;
        this.allowedTools = allowedTools == null ? Set.of() : Set.copyOf(allowedTools);
        this.context = context;
        this.recorder = recorder == null ? new ToolRunRecorder() : recorder;
    }

    @Override
    public String getName() {
        return delegate.name();
    }

    @Override
    public String getDescription() {
        return delegate.description();
    }

    @Override
    public Map<String, Object> getParameters() {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (RecordComponent component : delegate.inputType().getRecordComponents()) {
            Map<String, Object> property = new LinkedHashMap<>();
            property.put("type", jsonType(component.getType()));
            properties.put(component.getName(), property);
        }
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        // 不声明 required：必填由工具自身校验（可给出中文提示），
        // 否则 AgentScope 会在调用前拦下并抛出英文参数校验错，文案层拿到的是内部措辞。
        return schema;
    }

    @Override
    public boolean isReadOnly() {
        return delegate.permission() == Permission.READ_ONLY;
    }

    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(() -> {
            Map<String, Object> arguments = param == null || param.getInput() == null
                    ? Map.of() : param.getInput();
            try {
                checkPermission();
            } catch (ToolNotAllowedException e) {
                recorder.recordDenied(delegate.name());
                // 不抛给 agent：抛出会让整轮中断或把英文异常喂给模型；这里回一条中文说明，
                // 用户文案由运行时按 recorder 里的「被拒」统一给出
                return ToolResultBlock.error("未执行：这项操作会修改数据，需要用户先授权。");
            }
            ToolRunRecorder.Run previous = recorder.previous(delegate.name(), arguments).orElse(null);
            if (previous != null) {
                return ToolResultBlock.text(previous.summary());
            }
            try {
                Object result = delegate.invoke(bind(arguments), context);
                String text = textOf(result);
                recorder.recordOk(delegate.name(), arguments, text);
                if (result instanceof ToolResult toolResult && toolResult.data() instanceof Map<?, ?> data) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typed = (Map<String, Object>) data;
                    recorder.recordData(typed);
                }
                return ToolResultBlock.text(text);
            } catch (RuntimeException e) {
                recorder.recordError(delegate.name(), arguments, messageOf(e));
                return ToolResultBlock.error("未执行：" + messageOf(e));
            }
        });
    }

    /** 授权判定：写操作必须显式列入 allowedTools。 */
    void checkPermission() {
        if (delegate.permission() == Permission.READ_ONLY) {
            return;
        }
        if (!allowedTools.contains(delegate.name())) {
            throw new ToolNotAllowedException(delegate.name(), "写操作须在 allowedTools 显式授权");
        }
    }

    private Object bind(Map<String, Object> arguments) {
        if (arguments == null || arguments.isEmpty()) {
            return MAPPER.convertValue(Map.of(), delegate.inputType());
        }
        return MAPPER.convertValue(arguments, delegate.inputType());
    }

    private static String textOf(Object result) {
        if (result == null) {
            return "";
        }
        if (result instanceof ToolResult toolResult) {
            return toolResult.summary() == null ? "" : toolResult.summary();
        }
        if (result instanceof String s) {
            return s;
        }
        try {
            return MAPPER.writeValueAsString(result);
        } catch (Exception e) {
            return String.valueOf(result);
        }
    }

    private static String messageOf(Throwable e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static String jsonType(Class<?> type) {
        if (type == int.class || type == Integer.class || type == long.class || type == Long.class) {
            return "integer";
        }
        if (type == boolean.class || type == Boolean.class) {
            return "boolean";
        }
        if (type == double.class || type == Double.class || type == float.class || type == Float.class) {
            return "number";
        }
        if (type.isArray() || List.class.isAssignableFrom(type)) {
            return "array";
        }
        if (Map.class.isAssignableFrom(type)) {
            return "object";
        }
        return "string";
    }
}

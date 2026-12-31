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
 * {@code allowedTools} 里显式出现，否则返回中文「需要授权」说明。授权清单、调用身份与记录器
 * 优先从当前调用的 {@link DialogueRunContext} 读取，使同一工具实例可安全服务并发会话与子 Agent；
 * 构造注入仅供既有单测直接调用。</p>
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

    /** 仅绑定工具本身，授权与记录随每次调用的 {@link DialogueRunContext} 决定。 */
    @SuppressWarnings("unchecked")
    public AuthorizingAgentTool(AgentTool<?, ?> delegate) {
        this.delegate = (AgentTool<Object, Object>) delegate;
        this.allowedTools = Set.of();
        this.context = null;
        this.recorder = null;
    }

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

    // [9] 授权闸门：模型调工具的唯一入口。来源是 [8] 的 Toolkit 路由；去向是下面的 delegate.invoke
    //（落到 [10] 工具实现、必要时由 [11] 改数据）；正常信号是 recorder.recordOk 记下「工具+入参+结果摘要」。
    // 失败分界：只读直接放行，写工具必须在本轮 allowedTools 内；被拒时回一句中文说明而不抛异常
    //（抛出会中断整轮，或把英文异常喂给模型）；同一「工具+入参」已成功执行过则复用首次结果，避免重复写入。
    @Override
    public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
        return Mono.fromCallable(() -> {
            Map<String, Object> arguments = param == null || param.getInput() == null
                    ? Map.of() : param.getInput();
            DialogueRunContext run = param == null ? null : DialogueRunContext.from(param.getRuntimeContext());
            Set<String> effectiveAllowed = run == null ? allowedTools : run.allowedTools();
            ToolRunRecorder effectiveRecorder = run == null ? recorder : run.recorder();
            ToolContext effectiveContext = run != null && run.toolContext() != null ? run.toolContext() : context;
            try {
                checkPermission(effectiveAllowed);
            } catch (ToolNotAllowedException e) {
                if (effectiveRecorder != null) {
                    effectiveRecorder.recordDenied(delegate.name());
                }
                // 不抛给 agent：抛出会让整轮中断或把英文异常喂给模型；这里回一条中文说明，
                // 用户文案由运行时按 recorder 里的「被拒」统一给出
                return ToolResultBlock.error("未执行：这项操作会修改数据，需要用户先授权。");
            }
            if (effectiveRecorder != null) {
                ToolRunRecorder.Run previous = effectiveRecorder.previous(delegate.name(), arguments).orElse(null);
                if (previous != null) {
                    return ToolResultBlock.text(previous.summary());
                }
            }
            try {
                //TODO  调用工具
                Object result = delegate.invoke(bind(arguments), effectiveContext);
                String text = textOf(result);
                if (effectiveRecorder != null) {
                    effectiveRecorder.recordOk(delegate.name(), arguments, text);
                }
                if (result instanceof ToolResult toolResult && toolResult.data() instanceof Map<?, ?> data) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typed = (Map<String, Object>) data;
                    if (effectiveRecorder != null) {
                        effectiveRecorder.recordData(typed, toolResult.truncated());
                    }
                }
                return ToolResultBlock.text(text);
            } catch (RuntimeException e) {
                if (effectiveRecorder != null) {
                    effectiveRecorder.recordError(delegate.name(), arguments, messageOf(e));
                }
                return ToolResultBlock.error("未执行：" + messageOf(e));
            }
        });
    }

    /** 无调用上下文时的授权判定（兼容既有直接构造调用）。 */
    void checkPermission() {
        checkPermission(allowedTools);
    }

    /** 授权判定：写操作必须显式列入本轮 allowedTools。 */
    private void checkPermission(Set<String> effectiveAllowed) {
        // [9] 默认拒绝的判定点：只读放行，写工具必须出现在本轮授权清单里，否则调用方会得到「需要授权」。
        if (delegate.permission() == Permission.READ_ONLY) {
            return;
        }
        if (effectiveAllowed == null || !effectiveAllowed.contains(delegate.name())) {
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

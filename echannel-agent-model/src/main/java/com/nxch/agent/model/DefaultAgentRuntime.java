package com.nxch.agent.model;

import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * 默认运行时：单轮推理占位实现。
 *
 * <p>P0 阶段用于打通「接入 -> 守门 -> 模型 -> 审计」链路；
 * P3 阶段由 AgentScope 适配层替换为多轮 ReAct 循环，本类保留作为降级实现。</p>
 */
@Component
public class DefaultAgentRuntime implements AgentRuntime {

    private static final String SYSTEM_PROMPT = """
            你是宁夏移动电渠的排障助手，只能依据给定材料回答。
            回答必须包含四部分：
            1. 结论：一句话根因或判断
            2. 证据：带来源与位置；没有证据时明确写「无证据」
            3. 建议：标注风险等级与是否需要人工审批
            4. 置信度：high / medium / low
            禁止编造材料中未出现的组件名、配置项或错误码。
            材料不足时输出「未决问题」，不得猜测。
            """;

    private final ModelGateway modelGateway;
    private final ToolRegistry toolRegistry;

    public DefaultAgentRuntime(ModelGateway modelGateway, ToolRegistry toolRegistry) {
        this.modelGateway = modelGateway;
        this.toolRegistry = toolRegistry;
    }

    @Override
    public AgentReply invoke(AgentRequest request, ToolContext context) {
        String taskId = TraceContext.taskId().orElseGet(() -> UUID.randomUUID().toString());
        String toolHint = toolRegistry.names().isEmpty()
                ? "无"
                : String.join(", ", toolRegistry.names());

        List<ModelMessage> messages = List.of(
                ModelMessage.system(SYSTEM_PROMPT + "\n当前会话可用工具: " + toolHint),
                ModelMessage.user(request.input())
        );

        try {
            ModelResponse response = modelGateway.chat(messages, ModelOptions.defaults());
            Usage usage = new Usage(response.promptTokens(), response.completionTokens(), 0, response.model());
            return new AgentReply(taskId, response.content(), List.of(), Confidence.MEDIUM,
                    List.of(), usage, response.degraded(), response.degradeReason());
        } catch (ModelAccessDeniedException e) {
            return AgentReply.degraded(taskId,
                    "请求中包含禁止出网的数据，已在守门层拦截。请先脱敏或改用本地模型通道。",
                    e.getMessage());
        } catch (RuntimeException e) {
            return AgentReply.degraded(taskId,
                    "模型通道暂不可用，已降级为文本提示。",
                    e.getMessage());
        }
    }
}

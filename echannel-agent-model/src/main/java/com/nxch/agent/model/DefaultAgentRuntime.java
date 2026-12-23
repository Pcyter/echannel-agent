package com.nxch.agent.model;

import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.DialoguePersona;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * 默认运行时：单轮问答实现。
 *
 * <p>负责「接入 -> 守门 -> 模型 -> 审计」链路，并按 {@link DialoguePersona} 的平台定位与回答结构作答；
 * 多轮工具编排由上层对话运行时承担，本类同时作为其自然回答与异常降级的回退实现。</p>
 */
@Component
public class DefaultAgentRuntime implements AgentRuntime {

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
                ModelMessage.system(DialoguePersona.systemPrompt(toolHint)),
                ModelMessage.user(request.input())
        );

        try {
            ModelResponse response = modelGateway.chat(messages, ModelOptions.defaults());
            Usage usage = new Usage(response.promptTokens(), response.completionTokens(), 0, response.model());
            return new AgentReply(taskId, response.content(), List.of(), Confidence.MEDIUM,
                    List.of(), usage, response.degraded(), response.degradeReason());
        } catch (ModelAccessDeniedException e) {
            return AgentReply.degraded(taskId,
                    "输入中包含疑似密钥或敏感凭据，为保护数据安全已在出网前拦截。请删除相关内容后重试。",
                    "出网内容被安全策略拦截：" + e.getMessage());
        } catch (RuntimeException e) {
            return AgentReply.degraded(taskId,
                    "助手暂时无法连接模型服务，请稍后重试。",
                    "模型通道异常：" + e.getMessage());
        }
    }
}

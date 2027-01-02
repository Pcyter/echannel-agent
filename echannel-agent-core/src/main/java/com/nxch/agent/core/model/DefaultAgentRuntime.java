package com.nxch.agent.core.model;

import com.nxch.agent.core.guard.DenialReason;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.attachment.ResolvedAttachment;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.DialoguePersona;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 默认运行时：单轮问答实现。
 *
 * <p>负责「接入 -> 守门 -> 模型 -> 审计」链路，并按 {@link DialoguePersona} 的平台定位与回答结构作答；
 * 多轮工具编排由上层对话运行时承担，本类同时作为其自然回答与异常降级的回退实现。</p>
 */
@Component
@RequiredArgsConstructor
public class DefaultAgentRuntime implements AgentRuntime {

    private final ModelGateway modelGateway;
    private final ToolRegistry toolRegistry;

    @Override
    public AgentReply invoke(AgentRequest request, ToolContext context) {
        String taskId = TraceContext.taskId().orElseGet(() -> UUID.randomUUID().toString());
        String toolHint = toolRegistry.names().isEmpty()
                ? "无"
                : String.join(", ", toolRegistry.names());

        List<ModelMessage> messages = List.of(
                ModelMessage.system(DialoguePersona.systemPrompt(toolHint)),
                userMessage(request)
        );

        try {
            ModelResponse response = modelGateway.chat(messages, ModelOptions.defaults());
            Usage usage = new Usage(response.promptTokens(), response.completionTokens(), 0, response.model());
            return new AgentReply(taskId, response.content(), List.of(), Confidence.MEDIUM,
                    List.of(), usage, response.degraded(), response.degradeReason());
        } catch (ModelAccessDeniedException e) {
            DenialReason kind =
                    DenialReason.of(e.getMessage());
            String userText = switch (kind) {
                case OVERSIZED -> "输入内容超过单次上限，未能完整发出。请精简或拆分为更短的内容后重试。";
                case SENSITIVE -> "输入中包含疑似密钥或敏感凭据，为保护数据安全已在出网前拦截。请删除相关内容后重试。";
                default -> "输入内容被安全策略拦截，请核对后重试。";
            };
            // 内部标记用类别前缀（D5）：UserFacingText.classify 据此区分超限与密钥，避免超限误报「疑似密钥」
            String internalReason = switch (kind) {
                case OVERSIZED -> "出网内容超限拦截：" + e.getMessage();
                default -> "出网内容被安全策略拦截：" + e.getMessage();
            };
            return AgentReply.degraded(taskId, userText, internalReason);
        } catch (RuntimeException e) {
            return AgentReply.degraded(taskId,
                    "助手暂时无法连接模型服务，请稍后重试。",
                    "模型通道异常：" + e.getMessage());
        }
    }

    /** 把本轮附件拼进用户消息：图片转 {@code image_url} 内容块，文档提取文本并入正文。 */
    private static ModelMessage userMessage(AgentRequest request) {
        List<ResolvedAttachment> attachments = request.attachments();
        if (attachments.isEmpty()) {
            return ModelMessage.user(request.input());
        }
        StringBuilder text = new StringBuilder(request.input() == null ? "" : request.input());
        for (ResolvedAttachment attachment : attachments) {
            if (attachment.isDocument()) {
                text.append("\n\n【文档附件：").append(attachment.fileName()).append("】\n")
                        .append(attachment.content());
            }
        }
        if (text.toString().isBlank()) {
            text.append("请描述并分析附件内容。");
        }
        List<ModelContentBlock> blocks = new ArrayList<>();
        blocks.add(ModelContentBlock.text(text.toString()));
        for (ResolvedAttachment attachment : attachments) {
            if (attachment.isImage()) {
                blocks.add(ModelContentBlock.imageUrl(attachment.content()));
            }
        }
        return ModelMessage.withBlocks("user", text.toString(), blocks);
    }
}

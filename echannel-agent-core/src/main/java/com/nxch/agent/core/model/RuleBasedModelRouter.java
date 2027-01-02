package com.nxch.agent.core.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 确定性规则路由：不发起额外大模型调用。
 *
 * <p>优先级：含图 → 视觉角色；标记推理/工具调用 → 推理角色；其余纯文本 → 轻量角色。
 * 首选之后最多附一个降级候选。</p>
 */
public class RuleBasedModelRouter implements ModelRouter {

    private static final String TOOL_HINT_PREFIX = "可用工具：";

    @Override
    public List<String> candidates(List<ModelMessage> messages, RoutingSnapshot snapshot, RoutingContext context) {
        String primary;
        if (hasImage(messages)) {
            primary = snapshot.vision();
        } else if ((context != null && context.reasoningTask()) || hasToolHint(messages)) {
            primary = snapshot.reasoning();
        } else {
            primary = snapshot.lightweight();
        }
        if (hasImage(messages) && !snapshot.supportsVision(primary)) {
            return List.of();
        }
        if (primary.isEmpty() || snapshot.channel(primary) == null) {
            // 首选角色未配置时退到任意可用文本通道，绝不把图片发给不支持多模态的通道
            if (hasImage(messages)) {
                return List.of();
            }
            primary = snapshot.channelIds().stream()
                    .findFirst().orElse("");
        }
        if (primary.isEmpty()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        result.add(primary);
        String fallback = snapshot.fallbackFor(primary);
        if (!fallback.isEmpty()) {
            result.add(fallback);
        }
        return List.copyOf(result);
    }

    private static boolean hasImage(List<ModelMessage> messages) {
        if (messages == null) {
            return false;
        }
        for (ModelMessage message : messages) {
            for (ModelContentBlock block : message.contentBlocks()) {
                if (block.isImage()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasToolHint(List<ModelMessage> messages) {
        if (messages == null) {
            return false;
        }
        for (ModelMessage message : messages) {
            if ("system".equals(message.role()) && message.content() != null
                    && message.content().contains(TOOL_HINT_PREFIX)) {
                return true;
            }
        }
        return false;
    }
}

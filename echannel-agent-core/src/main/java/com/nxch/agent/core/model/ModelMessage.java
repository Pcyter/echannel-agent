package com.nxch.agent.core.model;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 送入模型的一轮消息。
 *
 * <p>{@code content} 为纯文本内容（既有链路保持不变）；{@code contentBlocks} 为可选的多模态内容块，
 * 为空表示纯文本消息，非空时由模型通道按自身协议序列化为内容数组。既有构造点只需两参构造器，
 * 无需改动。</p>
 */
public record ModelMessage(String role, String content, List<ModelContentBlock> contentBlocks) {

    public ModelMessage {
        content = content == null ? "" : content;
        contentBlocks = contentBlocks == null ? List.of() : List.copyOf(contentBlocks);
    }

    public ModelMessage(String role, String content) {
        this(role, content, List.of());
    }

    public static ModelMessage system(String content) {
        return new ModelMessage("system", content);
    }

    public static ModelMessage user(String content) {
        return new ModelMessage("user", content);
    }

    public static ModelMessage assistant(String content) {
        return new ModelMessage("assistant", content);
    }

    /** 带多模态内容块的消息（如用户消息同时携带文本与图片）。 */
    public static ModelMessage withBlocks(String role, String content, List<ModelContentBlock> blocks) {
        return new ModelMessage(role, content, blocks);
    }

    public boolean hasContentBlocks() {
        return !contentBlocks.isEmpty();
    }

    /**
     * 纯文本视图：优先取 {@code content}，为空时拼接文本类内容块；图片类内容块被忽略。
     */
    public String plainText() {
        if (content != null && !content.isBlank()) {
            return content;
        }
        return contentBlocks.stream()
                .filter(ModelContentBlock::isText)
                .map(ModelContentBlock::value)
                .filter(text -> text != null && !text.isBlank())
                .collect(Collectors.joining("\n"));
    }
}

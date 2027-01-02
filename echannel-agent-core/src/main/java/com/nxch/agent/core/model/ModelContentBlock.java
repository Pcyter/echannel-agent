package com.nxch.agent.core.model;

/**
 * 多模态消息内容块。
 *
 * <p>{@code type=text} 时 {@code value} 为文本；{@code type=image_url} 时 {@code value} 为
 * Data URI 或可访问 URL。只做数据承载，序列化格式由各模型通道按自身协议拼装。</p>
 */
public record ModelContentBlock(String type, String value) {

    public static final String TYPE_TEXT = "text";
    public static final String TYPE_IMAGE_URL = "image_url";

    public ModelContentBlock {
        if (!TYPE_TEXT.equals(type) && !TYPE_IMAGE_URL.equals(type)) {
            throw new IllegalArgumentException("不支持的内容块类型: " + type);
        }
        value = value == null ? "" : value;
    }

    public static ModelContentBlock text(String text) {
        return new ModelContentBlock(TYPE_TEXT, text);
    }

    public static ModelContentBlock imageUrl(String url) {
        return new ModelContentBlock(TYPE_IMAGE_URL, url);
    }

    public boolean isText() {
        return TYPE_TEXT.equals(type);
    }

    public boolean isImage() {
        return TYPE_IMAGE_URL.equals(type);
    }
}

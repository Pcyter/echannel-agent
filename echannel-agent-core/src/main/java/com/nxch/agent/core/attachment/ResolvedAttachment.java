package com.nxch.agent.core.attachment;

/**
 * 已解析的附件内容：编排器按 {@link AttachmentRef#attachmentId()} 取回并转换后，沿 {@code AgentRequest}
 * 传入运行时，由运行时注入本轮用户消息。
 *
 * @param kind    {@link Kind#IMAGE} 时 {@code content} 为 Data URI（{@code data:image/png;base64,...}）；
 *                {@link Kind#DOCUMENT} 时 {@code content} 为提取后的文本
 * @param content 已解析内容
 */
public record ResolvedAttachment(String attachmentId, String fileName, String contentType,
                                 Kind kind, String content) {

    public enum Kind {
        IMAGE,
        DOCUMENT
    }

    public ResolvedAttachment {
        fileName = fileName == null ? "" : fileName;
        contentType = contentType == null ? "" : contentType;
        content = content == null ? "" : content;
    }

    public boolean isImage() {
        return kind == Kind.IMAGE;
    }

    public boolean isDocument() {
        return kind == Kind.DOCUMENT;
    }
}

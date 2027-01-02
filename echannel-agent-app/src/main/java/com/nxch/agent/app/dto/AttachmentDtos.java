package com.nxch.agent.app.dto;

/**
 * 附件接口前后端交互类型。
 */
public final class AttachmentDtos {

    private AttachmentDtos() {
    }

    /**
     * 上传成功回执。
     *
     * @param attachmentId 附件标识（对话请求与历史记录引用它）
     * @param fileName     原始文件名
     * @param contentType  归一化后的 MIME 类型
     * @param size         文件字节数
     * @param url          可访问地址（相对应用根路径，如 {@code /api/v1/chat/attachments/{id}}）
     */
    public record AttachmentUploadView(String attachmentId, String fileName, String contentType,
                                       long size, String url) {
    }
}

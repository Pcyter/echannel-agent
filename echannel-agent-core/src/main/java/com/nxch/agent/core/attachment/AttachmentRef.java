package com.nxch.agent.core.attachment;

/**
 * 附件引用：只描述附件标识、文件名与类型，不携带内容本身。
 *
 * <p>由上传接口返回、随对话请求与对话历史保存；模型调用前再按 {@code attachmentId} 取回内容。</p>
 */
public record AttachmentRef(String attachmentId, String fileName, String contentType) {

    public AttachmentRef {
        fileName = fileName == null ? "" : fileName;
        contentType = contentType == null ? "" : contentType;
    }
}

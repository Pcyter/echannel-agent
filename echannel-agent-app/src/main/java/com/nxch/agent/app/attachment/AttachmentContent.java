package com.nxch.agent.app.attachment;

/**
 * 已保存的附件内容与元数据（按 userId 隔离读取）。
 *
 * @param attachmentId 附件标识
 * @param fileName     原始文件名
 * @param contentType  归一化后的 MIME 类型
 * @param data         文件字节
 * @param uploadedAt   上传时间（epoch 毫秒）
 */
public record AttachmentContent(String attachmentId, String fileName, String contentType,
                                byte[] data, long uploadedAt) {
}

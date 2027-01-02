package com.nxch.agent.app.attachment;

import com.nxch.agent.core.attachment.AttachmentRef;

import java.util.Optional;

/**
 * 附件存储端口：保存上传文件、按归属用户取回、清理过期文件。
 *
 * <p>当前实现为本地磁盘存储；接口保留对象存储等后端替换缝，调用方不感知存储介质。</p>
 */
public interface AttachmentService {

    /**
     * 保存附件并返回引用。
     *
     * @throws AttachmentStorageException 存储失败（磁盘不可写等）
     */
    AttachmentRef store(String userId, String fileName, String contentType, byte[] content);

    /** 按归属用户读取附件内容；不存在、无权限或已过期时返回空。 */
    Optional<AttachmentContent> load(String userId, String attachmentId);

    /** 附件是否仍可读（未过期且归属当前用户）。 */
    boolean exists(String userId, String attachmentId);

    /** 清理超过保留期的附件文件与元数据。 */
    void purgeExpired();
}

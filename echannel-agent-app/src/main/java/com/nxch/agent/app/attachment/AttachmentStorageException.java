package com.nxch.agent.app.attachment;

/** 附件存储读写失败；上层转换为面向用户的可读提示。 */
public class AttachmentStorageException extends RuntimeException {

    public AttachmentStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}

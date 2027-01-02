package com.nxch.agent.runtime.profile;

/** 画像存储不可用或序列化失败；由服务层转换为可读降级结果，不向对话主链路抛出。 */
public class ProfileMemoryStorageException extends RuntimeException {

    public ProfileMemoryStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}

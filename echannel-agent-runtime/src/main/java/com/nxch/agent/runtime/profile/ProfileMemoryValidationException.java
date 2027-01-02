package com.nxch.agent.runtime.profile;

/** 画像显式保存/删除请求未通过字段、容量或内容校验；消息可直接面向用户展示。 */
public class ProfileMemoryValidationException extends IllegalArgumentException {

    public ProfileMemoryValidationException(String message) {
        super(message);
    }
}

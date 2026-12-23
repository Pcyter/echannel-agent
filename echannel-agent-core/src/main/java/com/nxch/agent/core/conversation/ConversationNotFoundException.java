package com.nxch.agent.core.conversation;

/**
 * 会话不存在、已被删除或已过期。文案面向使用者，不暴露存储细节。
 */
public class ConversationNotFoundException extends RuntimeException {

    public ConversationNotFoundException() {
        super("会话不存在，可能已过期；可以新建一个会话重新开始。");
    }
}

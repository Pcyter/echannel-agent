package com.nxch.agent.core.session;

/** 会话复合键，用于跨用户隔离与会话枚举。 */
public record SessionKey(String userId, String sessionId) {
}

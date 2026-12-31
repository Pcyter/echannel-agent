package com.nxch.agent.core.session;

import java.util.Optional;
import java.util.Set;

public interface SessionStore {

    Optional<SessionData> load(String sessionId);

    void save(SessionData data);

    void delete(String sessionId);

    /**
     * 按用户隔离读取会话。默认实现忽略 userId 以兼容旧存储；
     * 支持隔离的实现应覆盖为 (userId, sessionId) 复合键，避免同 sessionId 的跨用户槽位继承。
     */
    default Optional<SessionData> load(String userId, String sessionId) {
        return load(sessionId);
    }

    /** 按用户隔离保存会话；语义同 {@link #load(String, String)}。 */
    default void save(String userId, SessionData data) {
        save(data);
    }

    /** 按用户隔离删除会话；语义同 {@link #load(String, String)}。 */
    default void delete(String userId, String sessionId) {
        delete(sessionId);
    }

    /** 枚举当前存储中的 (userId, sessionId) 复合键；不支持枚举的实现返回空集。 */
    default Set<SessionKey> listSessionKeys() {
        return Set.of();
    }

    /** 存储实现名称，用于健康检查 */
    String type();
}

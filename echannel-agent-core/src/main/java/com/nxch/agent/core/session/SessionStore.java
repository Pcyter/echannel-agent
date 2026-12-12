package com.nxch.agent.core.session;

import java.util.Optional;

public interface SessionStore {

    Optional<SessionData> load(String sessionId);

    void save(SessionData data);

    void delete(String sessionId);

    /** 存储实现名称，用于健康检查 */
    String type();
}

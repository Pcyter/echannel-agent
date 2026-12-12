package com.nxch.agent.core.session;

import java.time.Instant;

public record SessionMessage(String role, String content, Instant ts) {

    public static SessionMessage of(String role, String content) {
        return new SessionMessage(role, content, Instant.now());
    }
}

package com.nxch.agent.core.guard;

public interface AuditLogger {

    void record(AuditEvent event);
}

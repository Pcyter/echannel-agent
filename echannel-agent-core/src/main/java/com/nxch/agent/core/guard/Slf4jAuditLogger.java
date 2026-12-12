package com.nxch.agent.core.guard;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 默认审计输出：独立 logger（AUDIT），单行 key=value，便于采集。
 * 生产环境应由 app 模块替换为落库实现，这里只保证不丢且不含原文。
 */
@Component
public class Slf4jAuditLogger implements AuditLogger {

    private static final Logger AUDIT = LoggerFactory.getLogger("AUDIT");

    @Override
    public void record(AuditEvent e) {
        AUDIT.info("ts={} traceId={} taskId={} user={} action={} tool={} inHash={} outHash={} dataClass={} decision={} model={} pt={} ct={} latMs={}",
                e.ts(), e.traceId(), e.taskId(), e.userId(), e.action(), e.tool(),
                e.inputHash(), e.outputHash(), e.dataClass(), e.decision(), e.model(),
                e.promptTokens(), e.completionTokens(), e.latencyMs());
    }
}

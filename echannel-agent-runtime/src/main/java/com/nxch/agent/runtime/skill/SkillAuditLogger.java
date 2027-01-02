package com.nxch.agent.runtime.skill;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 任务 3.5：技能变更审计（独立 {@code AUDIT} logger，单行 key=value）。
 * 记录 userId、技能名、来源（UPLOAD、CHAT_CREATE、CHAT_FORK、GLOBAL_UPLOAD 等）、traceId、result、reasonCode；
 * 刻意不记录正文全文与服务器绝对路径（A6 红线：日志/审计不打正文；2.4 同口径）。
 * 例外说明：与 {@code Slf4jAuditLogger} 相同，审计需要按 logger 名路由独立 appender，故保留命名 logger。
 */
@Component
public class SkillAuditLogger {

    private static final Logger AUDIT = LoggerFactory.getLogger("AUDIT");

    /** reasonCode 有值时仅在 REJECTED 场景输出，SUCCESS 为 "-"，避免日志噪音。 */
    public void record(String userId, String skillName, String source, String traceId,
                       String result, String reasonCode) {
        AUDIT.info("event=skill_change userId={} skill={} source={} traceId={} result={} reason={}",
                userId, skillName, source, traceId, result,
                reasonCode == null ? "-" : reasonCode);
    }
}

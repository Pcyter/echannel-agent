package com.nxch.agent.runtime.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 对话历史配置：保留期、每用户会话上限、每会话轮次上限与列表摘要长度。
 */
@ConfigurationProperties(prefix = "agent.conversation")
public class ConversationProperties {

    /** 会话最后一次活跃后保留的天数。 */
    private int retentionDays = 7;
    /** 每个用户最多保留的会话数，超出淘汰最久未活跃的。 */
    private int maxSessions = 50;
    /** 每个会话最多保留的轮次数，超出淘汰最旧的。 */
    private int maxTurns = 50;
    /** 列表末条摘要的字符数。 */
    private int snippetLength = 60;

    public Duration retention() {
        return Duration.ofDays(retentionDays);
    }

    public int getRetentionDays() {
        return retentionDays;
    }

    public void setRetentionDays(int retentionDays) {
        this.retentionDays = retentionDays;
    }

    public int getMaxSessions() {
        return maxSessions;
    }

    public void setMaxSessions(int maxSessions) {
        this.maxSessions = maxSessions;
    }

    public int getMaxTurns() {
        return maxTurns;
    }

    public void setMaxTurns(int maxTurns) {
        this.maxTurns = maxTurns;
    }

    public int getSnippetLength() {
        return snippetLength;
    }

    public void setSnippetLength(int snippetLength) {
        this.snippetLength = snippetLength;
    }
}

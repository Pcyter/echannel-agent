package com.nxch.agent.core.runtime;

/**
 * 证据片段。必须带来源与位置，供人工复核；snippet 默认已脱敏。
 */
public record Evidence(
        String source,
        long line,
        String ts,
        String snippet,
        boolean masked
) {
}

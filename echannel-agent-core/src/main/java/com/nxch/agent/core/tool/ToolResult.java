package com.nxch.agent.core.tool;

/**
 * 工具执行结果。data 为可序列化对象，由上层决定是否入模。
 *
 * @param data      业务数据
 * @param truncated 是否因超过 maxResultBytes 被截断
 * @param summary   给模型看的摘要（可为空，为空时使用 data）
 */
public record ToolResult(Object data, boolean truncated, String summary) {

    public static ToolResult ok(Object data) {
        return new ToolResult(data, false, null);
    }

    public static ToolResult ok(Object data, String summary) {
        return new ToolResult(data, false, summary);
    }

    public static ToolResult truncated(Object data, String summary) {
        return new ToolResult(data, true, summary);
    }
}

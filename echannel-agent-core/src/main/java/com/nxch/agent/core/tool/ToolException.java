package com.nxch.agent.core.tool;

/**
 * 工具执行异常。message 会进入审计，但不得包含敏感原文。
 */
public class ToolException extends RuntimeException {

    private final String toolName;

    public ToolException(String toolName, String message) {
        super(message);
        this.toolName = toolName;
    }

    public ToolException(String toolName, String message, Throwable cause) {
        super(message, cause);
        this.toolName = toolName;
    }

    public String getToolName() {
        return toolName;
    }
}

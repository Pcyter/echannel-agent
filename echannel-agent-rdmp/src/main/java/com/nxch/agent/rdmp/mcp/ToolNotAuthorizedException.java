package com.nxch.agent.rdmp.mcp;

/**
 * 工具调用被拒绝。抛出该异常时业务侧必须零写入。
 */
public class ToolNotAuthorizedException extends RuntimeException {

    private final String toolName;

    public ToolNotAuthorizedException(String toolName, String reason) {
        super(reason);
        this.toolName = toolName;
    }

    public String toolName() {
        return toolName;
    }
}

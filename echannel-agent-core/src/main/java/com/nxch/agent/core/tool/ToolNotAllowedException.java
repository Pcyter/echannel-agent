package com.nxch.agent.core.tool;

/**
 * 工具未注册或越权调用。P0 的默认拒绝语义由该异常承载。
 */
public class ToolNotAllowedException extends ToolException {

    private final String reason;

    public ToolNotAllowedException(String toolName, String reason) {
        super(toolName, "工具调用被拒绝: " + toolName + " -> " + reason);
        this.reason = reason;
    }

    public String getReason() {
        return reason;
    }
}

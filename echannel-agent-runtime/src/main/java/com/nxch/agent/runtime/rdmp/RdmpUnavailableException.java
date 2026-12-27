package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.core.tool.ToolException;

/**
 * RDMP 上游不可达（D-07 / RES-01）。与业务 1001「需求不存在」严格区分，
 * 解析链路不得吞掉该异常，否则会把上游故障误报为「编号不存在」或机械追问编号。
 */
public class RdmpUnavailableException extends ToolException {

    public RdmpUnavailableException(String toolName, String message, Throwable cause) {
        super(toolName, message, cause);
    }
}

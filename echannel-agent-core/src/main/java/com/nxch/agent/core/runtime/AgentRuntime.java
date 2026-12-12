package com.nxch.agent.core.runtime;

import com.nxch.agent.core.tool.ToolContext;

/**
 * Agent 运行时端口。AgentScope 等具体框架只通过该端口接入，
 * 业务代码不得直接依赖框架 API，以便版本升级时只改适配层。
 */
public interface AgentRuntime {

    AgentReply invoke(AgentRequest request, ToolContext context);
}

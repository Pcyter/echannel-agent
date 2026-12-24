package com.nxch.agent.core.runtime;

import com.nxch.agent.core.tool.ToolContext;

import java.util.function.Consumer;

/**
 * Agent 运行时端口。AgentScope 等具体框架只通过该端口接入，
 * 业务代码不得直接依赖框架 API，以便版本升级时只改适配层。
 */
public interface AgentRuntime {

    AgentReply invoke(AgentRequest request, ToolContext context);

    /** 流式入口：在推理进行中逐条回调用户可见阶段进展，默认回退为阻塞调用。 */
    default AgentReply invokeStream(AgentRequest request, ToolContext context,
                                    Consumer<ThinkingEvent> progress) {
        return invoke(request, context);
    }
}

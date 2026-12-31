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

    /**
     * 流式入口（含正文增量）：除阶段进展外，把助手最终正文片段经 {@code answer} 实时回调；
     * 默认忽略正文增量并回退到三参流式入口。
     */
    default AgentReply invokeStream(AgentRequest request, ToolContext context,
                                    Consumer<ThinkingEvent> progress, AnswerStream answer) {
        return invokeStream(request, context, progress);
    }

    /**
     * 带取消/插话控制的流式入口。默认实现忽略控制并委托旧方法，
     * 保证同步链路与未改造实现保持既有行为。
     */
    default AgentReply invokeStream(AgentRequest request, ToolContext context,
                                    Consumer<ThinkingEvent> progress,
                                    TurnControl control,
                                    Consumer<InterjectionUpdate> interjectionSink) {
        return invokeStream(request, context, progress, AnswerStream.NONE, control, interjectionSink);
    }

    /**
     * 同时支持正文增量与取消/插话控制的流式入口。默认实现注册插话监听后
     * 回退到带正文增量的旧入口，保证未改造实现保持既有行为。
     */
    default AgentReply invokeStream(AgentRequest request, ToolContext context,
                                    Consumer<ThinkingEvent> progress, AnswerStream answer,
                                    TurnControl control,
                                    Consumer<InterjectionUpdate> interjectionSink) {
        if (control != null && interjectionSink != null) {
            control.setListener(interjectionSink);
        }
        return invokeStream(request, context, progress, answer);
    }
}

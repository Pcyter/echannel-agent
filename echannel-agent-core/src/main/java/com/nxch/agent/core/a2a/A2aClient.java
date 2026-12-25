package com.nxch.agent.core.a2a;

import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;

import java.util.Map;

/**
 * A2A 客户端统一适配端口。
 *
 * <p>业务侧只依赖本接口；当前实现走 HTTP+JSON / JSON-RPC（A2A 1.0），
 * 未来换用 `spring-ai-agent` 或其他 SDK 时只替换实现 Bean，不改调用方。</p>
 */
public interface A2aClient {

    /** 发现对端 A2A 1.0 AgentCard。 */
    A2aProtocol.AgentCard discover();

    /** 调用 SendMessage。 */
    JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams, A2aCallContext context);

    /** 调用 GetTask。 */
    JsonRpcResponse getTask(String taskId, A2aCallContext context);

    /** 调用上下文：透传身份、追踪与显式授权清单。 */
    record A2aCallContext(
            String userId,
            String traceId,
            String taskId,
            String sessionId,
            String allowedTools) {
    }
}

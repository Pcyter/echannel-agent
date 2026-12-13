package com.nxch.agent.rdmp.feign;

import org.springframework.stereotype.Component;

/**
 * Feign 降级实现：app 离线/超时/异常时返回降级响应。
 *
 * <p>注意：仅启用 Feign fallback 需要 circuit breaker 依赖；本实现配合
 * {@link AgentCallbackService} 的 try-catch 兜底，确保任何失败都不阻塞审批主流程。</p>
 */
@Component
public class AgentClientFallback implements AgentClient {

    @Override
    public TaskDispatchResponse run(TaskDispatchRequest request) {
        return TaskDispatchResponse.degraded("agent-app unavailable (fallback)");
    }
}

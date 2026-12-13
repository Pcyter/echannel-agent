package com.nxch.agent.rdmp.feign;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * FR-03-06：rdmp → app 审批通过回调（单向运行时调用，编译零依赖基线不变）。
 *
 * <p>url 直连不接注册中心（方案 D2）；目标接口复用 app 已有 POST /api/v1/tasks/run，app 侧零改动。
 * 失败由 {@link AgentCallbackService} 降级，不抛给审批链路。</p>
 */
@FeignClient(name = "agent-app", url = "${agent.app.base-url:http://localhost:8081}",
        fallback = AgentClientFallback.class)
public interface AgentClient {

    @PostMapping("/api/v1/tasks/run")
    TaskDispatchResponse run(@RequestBody TaskDispatchRequest request);
}

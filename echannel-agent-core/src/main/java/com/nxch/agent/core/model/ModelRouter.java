package com.nxch.agent.core.model;

import java.util.List;

/**
 * 请求级模型路由决策：返回候选通道的有序列表（首选 + 有界降级）。
 */
public interface ModelRouter {

    List<String> candidates(List<ModelMessage> messages, RoutingSnapshot snapshot, RoutingContext context);

    /** 可选路由上下文：由编排层标记当前轮是否为工具调用/复杂推理任务。 */
    record RoutingContext(boolean reasoningTask) {
        public static RoutingContext defaultContext() {
            return new RoutingContext(false);
        }
    }
}

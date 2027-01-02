package com.nxch.agent.core.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 不可变路由快照：每轮请求开始时取一次引用，热更新替换引用不影响在途请求。
 */
public record RoutingSnapshot(
        Map<String, GuardedModelGateway> channels,
        Map<String, ModelEntry.SafeView> entries,
        String vision,
        String reasoning,
        String lightweight,
        String fallback
) {
    public RoutingSnapshot {
        channels = Map.copyOf(channels);
        entries = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        vision = vision == null ? "" : vision;
        reasoning = reasoning == null ? "" : reasoning;
        lightweight = lightweight == null ? "" : lightweight;
        fallback = fallback == null ? "" : fallback;
    }

    public GuardedModelGateway channel(String id) {
        return channels.get(id);
    }

    public boolean supportsVision(String id) {
        GuardedModelGateway gateway = channel(id);
        return gateway != null && gateway.supportsMultimodal();
    }

    /** 首选通道之外的有界降级候选（最多一个）。 */
    public String fallbackFor(String primaryId) {
        if (fallback.isEmpty() || fallback.equals(primaryId)) {
            return "";
        }
        return channel(fallback) != null ? fallback : "";
    }

    public List<String> channelIds() {
        return List.copyOf(channels.keySet());
    }
}

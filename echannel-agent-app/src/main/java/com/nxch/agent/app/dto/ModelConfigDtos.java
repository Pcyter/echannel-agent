package com.nxch.agent.app.dto;

import com.nxch.agent.core.model.ModelEntry;

import java.util.List;

/** 管理端模型接入配置的请求/视图类型；凭证仅出现在请求中，视图只含掩码状态。 */
public final class ModelConfigDtos {

    private ModelConfigDtos() {
    }

    public record EntryRequest(
            String id,
            String name,
            String protocol,
            String baseUrl,
            String model,
            String credential,
            Boolean clearCredential,
            String authStyle,
            Boolean strictOutput,
            Boolean supportsMultimodal,
            Long connectTimeoutMs,
            Long readTimeoutMs,
            List<String> roles,
            Boolean enabled
    ) {
    }

    public record RoutingRequest(String vision, String reasoning, String lightweight, String fallback) {
    }

    public record RoutingView(String vision, String reasoning, String lightweight, String fallback,
                              boolean applied) {
    }

    public record ProbeView(boolean reachable, long elapsedMs, String message) {
    }

    public record ConfigView(List<ModelEntry.SafeView> entries, RoutingView routing) {
    }

    public record EnabledRequest(boolean enabled) {
    }
}

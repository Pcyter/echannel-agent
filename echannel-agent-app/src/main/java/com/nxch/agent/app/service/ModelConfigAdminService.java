package com.nxch.agent.app.service;

import com.nxch.agent.app.dto.ModelConfigDtos.ConfigView;
import com.nxch.agent.app.dto.ModelConfigDtos.EntryRequest;
import com.nxch.agent.app.dto.ModelConfigDtos.ProbeView;
import com.nxch.agent.app.dto.ModelConfigDtos.RoutingRequest;
import com.nxch.agent.app.dto.ModelConfigDtos.RoutingView;
import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.model.ModelEntry;
import com.nxch.agent.core.model.ModelRegistry;
import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.core.model.RoutingSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 管理端模型接入业务：管理员门禁、字段校验、热更新调用与不含凭证的审计。
 */
@Service
@RequiredArgsConstructor
public class ModelConfigAdminService {

    public static final class ModelConfigValidationException extends RuntimeException {
        public ModelConfigValidationException(String message) {
            super(message);
        }
    }

    public static final class ModelConfigUnavailableException extends RuntimeException {
        public ModelConfigUnavailableException(String message) {
            super(message);
        }
    }

    private static final Logger AUDIT = LoggerFactory.getLogger("AUDIT");

    private final ObjectProvider<ModelRegistry> registryProvider;
    private final GlobalSkillAdminService adminGate;

    public void requireAdmin() {
        adminGate.requireAdmin(AuthContext.get());
    }

    public ConfigView view() {
        requireAdmin();
        RoutingSnapshot snapshot = registry().snapshot();
        List<ModelEntry.SafeView> entries = new ArrayList<>(snapshot.entries().values());
        RoutingView routing = new RoutingView(snapshot.vision(), snapshot.reasoning(),
                snapshot.lightweight(), snapshot.fallback(), routingApplied(snapshot));
        return new ConfigView(entries, routing);
    }

    public ConfigView upsert(EntryRequest request) {
        requireAdmin();
        validate(request);
        ModelRegistry registry = registry();
        String id = request.id().trim();
        String credential = Boolean.TRUE.equals(request.clearCredential()) ? ""
                : request.credential() == null || request.credential().isBlank()
                ? registry.credentialOf(id) : request.credential().trim();
        ModelEntry entry = toEntry(request, id, credential);
        try {
            registry.upsert(entry, "", "", "", "");
            audit("UPSERT", id, "SUCCESS", null);
        } catch (IllegalArgumentException e) {
            audit("UPSERT", id, "REJECTED", e.getMessage());
            throw new ModelConfigValidationException(e.getMessage());
        }
        return view();
    }

    public ConfigView setEnabled(String id, boolean enabled) {
        requireAdmin();
        try {
            registry().setEnabled(id, enabled);
            audit("SET_ENABLED", id, "SUCCESS", null);
        } catch (IllegalArgumentException e) {
            audit("SET_ENABLED", id, "REJECTED", "not_found");
            throw new ModelConfigValidationException(e.getMessage());
        }
        return view();
    }

    public ConfigView delete(String id) {
        requireAdmin();
        try {
            registry().delete(id);
            audit("DELETE", id, "SUCCESS", null);
        } catch (IllegalArgumentException e) {
            audit("DELETE", id, "REJECTED", "not_found");
            throw new ModelConfigValidationException(e.getMessage());
        }
        return view();
    }

    public ConfigView saveRouting(RoutingRequest request) {
        requireAdmin();
        RoutingSnapshot current = registry().snapshot();
        validateRoutingTarget("视觉角色", request.vision(), current, true);
        validateRoutingTarget("推理角色", request.reasoning(), current, false);
        validateRoutingTarget("轻量角色", request.lightweight(), current, false);
        validateRoutingTarget("降级角色", request.fallback(), current, false);
        RoutingSnapshot snapshot = registry().saveRouting(
                request.vision(), request.reasoning(), request.lightweight(), request.fallback());
        audit("ROUTING", "roles", "SUCCESS", null);
        return new ConfigView(new ArrayList<>(snapshot.entries().values()),
                new RoutingView(snapshot.vision(), snapshot.reasoning(),
                        snapshot.lightweight(), snapshot.fallback(), routingApplied(snapshot)));
    }

    public ProbeView probe(String id) {
        requireAdmin();
        long start = System.currentTimeMillis();
        try {
            ModelResponse response = registry().probe(id);
            long elapsed = System.currentTimeMillis() - start;
            audit("PROBE", id, "SUCCESS", null);
            return new ProbeView(true, elapsed, "连接正常，模型返回 " + response.model());
        } catch (IllegalArgumentException e) {
            audit("PROBE", id, "REJECTED", "not_found");
            throw new ModelConfigValidationException(e.getMessage());
        } catch (RuntimeException e) {
            long elapsed = System.currentTimeMillis() - start;
            String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            // 远端错误原文可能含端点或凭证片段，仅保留经过净化的类别信息
            String safe = reason.replaceAll("(?i)bearer\\s+\\S+", "Bearer ***");
            audit("PROBE", id, "FAILED", e.getClass().getSimpleName());
            return new ProbeView(false, elapsed, "连接失败：" + safe);
        }
    }

    private ModelRegistry registry() {
        ModelRegistry registry = registryProvider.getIfAvailable();
        if (registry == null) {
            throw new ModelConfigUnavailableException("模型多通道路由未启用，请开启 agent.model.routing.enabled");
        }
        return registry;
    }

    private static ModelEntry toEntry(EntryRequest request, String id, String credential) {
        return new ModelEntry(id, request.name().trim(), request.protocol(), request.baseUrl(),
                request.model(), credential, request.authStyle(),
                Boolean.TRUE.equals(request.strictOutput()),
                Boolean.TRUE.equals(request.supportsMultimodal()),
                request.connectTimeoutMs() == null ? 0L : request.connectTimeoutMs(),
                request.readTimeoutMs() == null ? 0L : request.readTimeoutMs(),
                request.roles() == null ? List.of() : request.roles(),
                request.enabled() == null || request.enabled());
    }

    private static void validate(EntryRequest request) {
        if (request == null) {
            throw new ModelConfigValidationException("模型配置不能为空");
        }
        if (request.id() == null || request.id().isBlank()) {
            throw new ModelConfigValidationException("模型标识不能为空");
        }
        if (request.name() == null || request.name().isBlank()) {
            throw new ModelConfigValidationException("模型名称不能为空");
        }
        if (request.protocol() == null || request.protocol().isBlank()) {
            throw new ModelConfigValidationException("模型协议不能为空");
        }
        if (request.model() == null || request.model().isBlank()) {
            throw new ModelConfigValidationException("远端模型标识不能为空");
        }
        if (!ModelEntry.PROTOCOL_OLLAMA.equalsIgnoreCase(request.protocol())
                && (request.baseUrl() == null || request.baseUrl().isBlank())) {
            throw new ModelConfigValidationException("模型端点不能为空");
        }
        if ((request.connectTimeoutMs() != null && request.connectTimeoutMs() <= 0)
                || (request.readTimeoutMs() != null && request.readTimeoutMs() <= 0)) {
            throw new ModelConfigValidationException("超时必须为正数（毫秒）");
        }
    }

    private static void validateRoutingTarget(String role, String id, RoutingSnapshot snapshot, boolean vision) {
        if (id == null || id.isBlank()) {
            return;
        }
        String target = id.trim();
        if (snapshot.channel(target) == null) {
            throw new ModelConfigValidationException(role + "必须选择已启用且可构造的通道：" + id);
        }
        if (vision && !snapshot.supportsVision(target)) {
            throw new ModelConfigValidationException("视觉角色必须选择已开启「视觉能力」的通道：" + id);
        }
    }

    private static boolean routingApplied(RoutingSnapshot snapshot) {
        return !snapshot.vision().isEmpty() && snapshot.channel(snapshot.vision()) != null
                && !snapshot.lightweight().isEmpty() && snapshot.channel(snapshot.lightweight()) != null;
    }

    private static void audit(String action, String target, String result, String reason) {
        AUDIT.info("event=model_config_change userId={} target={} action={} traceId={} result={} reason={}",
                AuthContext.operator(), target, action, TraceContext.traceIdOr("-"), result,
                reason == null || reason.isBlank() ? "-" : reason);
    }
}

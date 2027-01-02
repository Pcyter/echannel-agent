package com.nxch.agent.core.model;

import com.nxch.agent.core.guard.AuditLogger;
import com.nxch.agent.core.guard.Gatekeeper;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 运行时模型注册表：合并 profile/env 默认条目与持久化配置，构造已守卫通道并发布不可变路由快照。
 *
 * <p>所有写操作先验证新配置并原子替换 {@link AtomicReference}，旧快照继续服务在途请求。</p>
 */
@Slf4j
public class ModelRegistry {

    public static final String DEFAULT_ZHIPU_BASE_URL = "https://open.bigmodel.cn/api/paas/v4";
    private static final String ENV_REF_PREFIX = "${";

    private final ModelConfigStore store;
    private final Gatekeeper gatekeeper;
    private final AuditLogger auditLogger;
    private final RoutingDefaults defaults;
    private final AtomicReference<RoutingSnapshot> current = new AtomicReference<>();
    private volatile ModelConfigStore.FileStamp loadedFingerprint;

    /** 例外：装配层传入配置标量并触发初始 reload，需保留手写构造器。 */
    public ModelRegistry(ModelConfigStore store, Gatekeeper gatekeeper, AuditLogger auditLogger,
                         RoutingDefaults defaults) {
        this.store = store;
        this.gatekeeper = gatekeeper;
        this.auditLogger = auditLogger;
        this.defaults = defaults == null ? RoutingDefaults.of() : defaults;
    }

    public RoutingSnapshot snapshot() {
        RoutingSnapshot snapshot = current.get();
        if (snapshot == null) {
            throw new IllegalStateException("模型路由快照尚未初始化");
        }
        ModelConfigStore.FileStamp fingerprint = store.fingerprint();
        if (!java.util.Objects.equals(fingerprint, loadedFingerprint)) {
            refreshFromDisk(snapshot);
        }
        return current.get();
    }

    /** 其他进程（如 app 管理端）写入共享配置文件后，runtime 下一轮请求前惰性重载。 */
    private synchronized void refreshFromDisk(RoutingSnapshot previous) {
        ModelConfigStore.FileStamp fingerprint = store.fingerprint();
        if (java.util.Objects.equals(fingerprint, loadedFingerprint)) {
            return;
        }
        try {
            ModelConfigStore.PersistedConfig persisted = store.load();
            RoutingSnapshot next = buildSnapshot(persisted);
            current.set(next);
            loadedFingerprint = fingerprint;
            log.info("model.registry.reloaded entries={} vision={} reasoning={} lightweight={} fallback={}",
                    next.entries().size(), next.vision(), next.reasoning(), next.lightweight(), next.fallback());
        } catch (RuntimeException e) {
            loadedFingerprint = fingerprint;
            log.error("model.registry.reload.failed reason={}", e.getMessage());
            current.set(previous);
        }
    }

    /** 启动加载；持久化文件缺失或损坏时回退 profile/env 默认条目。 */
    public synchronized RoutingSnapshot reload() {
        ModelConfigStore.PersistedConfig persisted = store.load();
        RoutingSnapshot next = buildSnapshot(persisted);
        current.set(next);
        loadedFingerprint = store.fingerprint();
        log.info("model.registry.loaded entries={} vision={} reasoning={} lightweight={} fallback={}",
                next.entries().size(), next.vision(), next.reasoning(), next.lightweight(), next.fallback());
        return next;
    }

    public synchronized RoutingSnapshot upsert(ModelEntry entry, String vision, String reasoning,
                                               String lightweight, String fallback) {
        ModelConfigStore.PersistedConfig existing = store.load();
        List<ModelEntry> entries = new ArrayList<>(existing.entries().stream()
                .filter(e -> !e.id().equals(entry.id())).toList());
        entries.add(entry);
        return commit(new ModelConfigStore.PersistedConfig(entries,
                firstNonBlank(vision, existing.vision()),
                firstNonBlank(reasoning, existing.reasoning()),
                firstNonBlank(lightweight, existing.lightweight()),
                firstNonBlank(fallback, existing.fallback())));
    }

    public synchronized RoutingSnapshot setEnabled(String id, boolean enabled) {
        ModelConfigStore.PersistedConfig existing = store.load();
        ModelEntry target = mergedEntries(existing).get(id);
        if (target == null) {
            throw new IllegalArgumentException("模型条目不存在: " + id);
        }
        List<ModelEntry> entries = new ArrayList<>(existing.entries().stream()
                .filter(e -> !e.id().equals(id)).toList());
        entries.add(copyOf(target, enabled));
        return commit(new ModelConfigStore.PersistedConfig(entries, existing.vision(),
                existing.reasoning(), existing.lightweight(), existing.fallback()));
    }

    public synchronized RoutingSnapshot delete(String id) {
        ModelConfigStore.PersistedConfig existing = store.load();
        ModelEntry target = mergedEntries(existing).get(id);
        if (target == null) {
            throw new IllegalArgumentException("模型条目不存在: " + id);
        }
        List<ModelEntry> entries = new ArrayList<>(existing.entries().stream()
                .filter(e -> !e.id().equals(id)).toList());
        // 默认条目不可凭空删除，以停用覆盖项保留；自定义条目直接移除
        if (defaultEntries().containsKey(id)) {
            entries.add(copyOf(target, false));
        }
        return commit(new ModelConfigStore.PersistedConfig(entries, existing.vision(),
                existing.reasoning(), existing.lightweight(), existing.fallback()));
    }

    public synchronized RoutingSnapshot saveRouting(String vision, String reasoning,
                                                    String lightweight, String fallback) {
        ModelConfigStore.PersistedConfig existing = store.load();
        return commit(new ModelConfigStore.PersistedConfig(existing.entries(), vision, reasoning, lightweight, fallback));
    }

    /** 仅供服务端更新时保留原凭证使用；不得写入日志或接口响应。 */
    public synchronized String credentialOf(String id) {
        ModelEntry entry = mergedEntries(store.load()).get(id);
        return entry == null ? "" : entry.credential();
    }

    /** 连通性探测：最小代价调用一次，不改动持久化配置，不泄露凭证。 */
    public synchronized ModelResponse probe(String id) {
        RoutingSnapshot snapshot = snapshot();
        GuardedModelGateway channel = snapshot.channel(id);
        if (channel == null) {
            throw new IllegalArgumentException("模型条目不存在或已停用: " + id);
        }
        return channel.chat(List.of(ModelMessage.user("ping")), new ModelOptions(1, 0.0));
    }

    private RoutingSnapshot commit(ModelConfigStore.PersistedConfig config) {
        RoutingSnapshot next = buildSnapshot(config); // 先构建校验，失败时保留旧快照
        store.save(config);
        current.set(next);
        loadedFingerprint = store.fingerprint();
        log.info("model.registry.updated entries={}", next.entries().size());
        return next;
    }

    private RoutingSnapshot buildSnapshot(ModelConfigStore.PersistedConfig persisted) {
        Map<String, ModelEntry> merged = mergedEntries(persisted);
        Map<String, GuardedModelGateway> channels = new LinkedHashMap<>();
        Map<String, ModelEntry.SafeView> views = new LinkedHashMap<>();
        for (ModelEntry entry : merged.values()) {
            if (!entry.enabled()) {
                views.put(entry.id(), entry.sanitized());
                continue;
            }
            RawModelGateway raw = buildGateway(entry);
            channels.put(entry.id(), new GuardedModelGateway(raw, gatekeeper, auditLogger));
            views.put(entry.id(), entry.sanitized());
        }
        String vision = firstNonBlank(persisted.vision(), defaults.vision());
        String reasoning = firstNonBlank(persisted.reasoning(), defaults.reasoning());
        String lightweight = firstNonBlank(persisted.lightweight(), defaults.lightweight());
        String fallback = firstNonBlank(persisted.fallback(), defaults.fallback());
        return new RoutingSnapshot(channels, views, vision, reasoning, lightweight, fallback);
    }

    private Map<String, ModelEntry> mergedEntries(ModelConfigStore.PersistedConfig persisted) {
        Map<String, ModelEntry> merged = new LinkedHashMap<>(defaultEntries());
        for (ModelEntry entry : persisted.entries()) {
            merged.put(entry.id(), entry);
        }
        return merged;
    }

    private Map<String, ModelEntry> defaultEntries() {
        String zhipuBase = envOrDefault("ZHIPU_BASE_URL", DEFAULT_ZHIPU_BASE_URL);
        String zhipuKey = envRef("ZHIPU_API_KEY");
        String newlandBase = envOrDefault("NEWLAND_BASE_URL", "http://172.32.150.226:4000");
        String newlandToken = envRef("NEWLAND_AUTH_TOKEN");
        String agnesBase = envOrDefault("AGNES_BASE_URL", "https://api.agnes-ai.cn/v1");
        String agnesKey = envRef("AGNES_API_KEY");
        List<ModelEntry> list = List.of(
                new ModelEntry("newland", "内部推理通道", ModelEntry.PROTOCOL_ANTHROPIC, newlandBase,
                        envOrDefault("NEWLAND_MODEL", "newland-coding"), newlandToken, "BEARER", true,
                        false, 10_000L, 3_000_000L, List.of(ModelEntry.ROLE_REASONING, ModelEntry.ROLE_FALLBACK), true),
                new ModelEntry("zhipu-vision", "智谱视觉 Flash", ModelEntry.PROTOCOL_OPENAI, zhipuBase,
                        envOrDefault("ZHIPU_VISION_MODEL", "glm-4.6v-flash"), zhipuKey, "BEARER", false,
                        true, 3_000L, 60_000L, List.of(ModelEntry.ROLE_VISION), true),
                new ModelEntry("zhipu-flash", "智谱文本 Flash", ModelEntry.PROTOCOL_OPENAI, zhipuBase,
                        envOrDefault("ZHIPU_MODEL", "glm-4.7-flash"), zhipuKey, "BEARER", false,
                        false, 3_000L, 60_000L,
                        List.of(ModelEntry.ROLE_LIGHTWEIGHT, ModelEntry.ROLE_FALLBACK), true),
                new ModelEntry("agnes", "Agnes 多模态", ModelEntry.PROTOCOL_ANTHROPIC, agnesBase,
                        envOrDefault("AGNES_MODEL", "agnes-3.0-flash"), agnesKey, "X_API_KEY", false,
                        true, 3_000L, 60_000L, List.of(ModelEntry.ROLE_VISION), true)
        );
        Map<String, ModelEntry> result = new LinkedHashMap<>();
        for (ModelEntry entry : list) {
            result.put(entry.id(), entry);
        }
        return result;
    }

    private static RawModelGateway buildGateway(ModelEntry entry) {
        String credential = entry.resolvedCredential();
        return switch (entry.protocol()) {
            case ModelEntry.PROTOCOL_OPENAI -> new OpenAiCompatibleRawModelGateway(
                    entry.id(), entry.baseUrl(), credential, entry.model(), entry.supportsMultimodal(),
                    entry.connectTimeoutMs(), entry.readTimeoutMs());
            case ModelEntry.PROTOCOL_ANTHROPIC -> new ConfigurableAnthropicRawModelGateway(
                    entry.id(), entry.baseUrl(), credential, entry.model(), entry.authStyle(),
                    entry.strictOutput(), entry.connectTimeoutMs(), entry.readTimeoutMs());
            case ModelEntry.PROTOCOL_OLLAMA -> new OllamaRawModelGateway(
                    entry.baseUrl(), entry.model(), entry.connectTimeoutMs(), entry.readTimeoutMs());
            default -> throw new IllegalArgumentException("不支持的模型协议: " + entry.protocol());
        };
    }

    private static ModelEntry copyOf(ModelEntry source, boolean enabled) {
        return new ModelEntry(source.id(), source.name(), source.protocol(), source.baseUrl(), source.model(),
                source.credential(), source.authStyle(), source.strictOutput(), source.supportsMultimodal(),
                source.connectTimeoutMs(), source.readTimeoutMs(), source.roles(), enabled);
    }

    private static String envOrDefault(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String envRef(String name) {
        return ENV_REF_PREFIX + name + "}";
    }

    private static String firstNonBlank(String first, String second) {
        return first != null && !first.isBlank() ? first.trim() : (second == null ? "" : second.trim());
    }

    /** 默认角色映射（由装配层从 agent.model.routing 注入）。 */
    public record RoutingDefaults(String vision, String reasoning, String lightweight, String fallback) {
        public static RoutingDefaults of() {
            return new RoutingDefaults("zhipu-vision", "newland", "zhipu-flash", "zhipu-flash");
        }
    }
}

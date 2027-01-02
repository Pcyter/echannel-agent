package com.nxch.agent.core.model;

import com.nxch.agent.core.guard.DefaultDataClassifier;
import com.nxch.agent.core.guard.DefaultGatekeeper;
import com.nxch.agent.core.guard.DefaultMasker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 注册表热更新、失败保留旧快照与凭证掩码。 */
class ModelRegistryTest {

    @TempDir
    Path tempDir;

    private ModelRegistry registry() {
        return new ModelRegistry(
                new ModelConfigStore(tempDir.resolve("model-config.json").toString()),
                new DefaultGatekeeper(new DefaultDataClassifier("L1"), new DefaultMasker(), 32768),
                event -> { },
                ModelRegistry.RoutingDefaults.of());
    }

    @Test
    void upsertSameProtocolModelsTakesEffectAtomically() {
        ModelRegistry registry = registry();
        RoutingSnapshot before = registry.reload();
        assertThat(before.channel("zhipu-flash")).isNotNull();
        assertThat(before.channel("kimi")).isNull();

        ModelEntry kimi = new ModelEntry("kimi", "Kimi", ModelEntry.PROTOCOL_OPENAI,
                "https://api.moonshot.cn/v1", "kimi-k2", "sk-kimi-secret", "BEARER",
                false, false, 3000L, 60000L, List.of(ModelEntry.ROLE_LIGHTWEIGHT), true);
        RoutingSnapshot after = registry.upsert(kimi, "", "", "kimi", "zhipu-flash");

        assertThat(after).isNotSameAs(before);
        assertThat(before.channel("kimi")).isNull(); // 在途请求持有旧快照不受影响
        assertThat(after.channel("kimi")).isNotNull();
        assertThat(after.lightweight()).isEqualTo("kimi");
        assertThat(after.entries().get("kimi").credentialStatus()).doesNotContain("sk-kimi-secret");
        assertThat(after.entries().get("kimi").credentialStatus()).contains("已配置");
    }

    @Test
    void invalidProtocolFailsWithoutBreakingCurrentSnapshot() {
        ModelRegistry registry = registry();
        RoutingSnapshot before = registry.reload();

        assertThatThrownBy(() -> registry.upsert(new ModelEntry("bad", "Bad", "UNKNOWN_PROTOCOL",
                "https://example.com", "m", "k", "BEARER", false, false, 1000L, 1000L,
                List.of(), true), "", "", "", ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(registry.snapshot()).isSameAs(before);
    }

    @Test
    void disableRemovesChannelButKeepsEntryVisible() {
        ModelRegistry registry = registry();
        registry.reload();
        RoutingSnapshot disabled = registry.setEnabled("zhipu-flash", false);
        assertThat(disabled.channel("zhipu-flash")).isNull();
        assertThat(disabled.entries()).containsKey("zhipu-flash");
        assertThat(disabled.entries().get("zhipu-flash").enabled()).isFalse();
    }

    @Test
    void persistedConfigSurvivesRestart() {
        ModelRegistry first = registry();
        first.upsert(new ModelEntry("minimax", "MiniMax", ModelEntry.PROTOCOL_OPENAI,
                "https://api.minimax.chat/v1", "MiniMax-M1", "${MINIMAX_API_KEY}", "BEARER",
                false, false, 3000L, 60000L, List.of(ModelEntry.ROLE_FALLBACK), true),
                "", "", "", "minimax");

        ModelRegistry restarted = registry();
        RoutingSnapshot snapshot = restarted.reload();
        assertThat(snapshot.channel("minimax")).isNotNull();
        assertThat(snapshot.fallback()).isEqualTo("minimax");
    }

    @Test
    void snapshotReloadsWhenFileWrittenByAnotherProcess() {
        ModelConfigStore shared = new ModelConfigStore(tempDir.resolve("model-config.json").toString());
        ModelRegistry runtime = new ModelRegistry(shared,
                new DefaultGatekeeper(new DefaultDataClassifier("L1"), new DefaultMasker(), 32768),
                event -> { }, ModelRegistry.RoutingDefaults.of());
        runtime.reload();
        assertThat(runtime.snapshot().channel("kimi")).isNull();

        // 模拟 app 管理端进程写共享配置文件
        shared.save(new ModelConfigStore.PersistedConfig(List.of(new ModelEntry("kimi", "Kimi",
                ModelEntry.PROTOCOL_OPENAI, "https://api.moonshot.cn/v1", "kimi-k2",
                "sk-kimi", "BEARER", false, false, 3000L, 60000L,
                List.of(ModelEntry.ROLE_LIGHTWEIGHT), true)), "", "", "kimi", "zhipu-flash"));

        assertThat(runtime.snapshot().channel("kimi")).isNotNull();
        assertThat(runtime.snapshot().lightweight()).isEqualTo("kimi");
    }
}

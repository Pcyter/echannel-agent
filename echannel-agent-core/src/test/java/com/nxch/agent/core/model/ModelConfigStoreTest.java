package com.nxch.agent.core.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 持久化读写往返、原子替换与损坏回退。 */
class ModelConfigStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void saveAndLoadRoundTrip() {
        Path file = tempDir.resolve("nested/model-config.json");
        ModelConfigStore store = new ModelConfigStore(file.toString());
        ModelEntry kimi = new ModelEntry("kimi", "Kimi", ModelEntry.PROTOCOL_OPENAI,
                "https://api.moonshot.cn/v1", "kimi-k2", "${MOONSHOT_API_KEY}", "BEARER",
                false, false, 3000L, 60000L, List.of(ModelEntry.ROLE_LIGHTWEIGHT), true);
        ModelConfigStore.PersistedConfig config = new ModelConfigStore.PersistedConfig(
                List.of(kimi), "zhipu-vision", "newland", "kimi", "zhipu-flash");

        store.save(config);
        ModelConfigStore.PersistedConfig loaded = new ModelConfigStore(file.toString()).load();

        assertThat(loaded.entries()).hasSize(1);
        assertThat(loaded.entries().get(0).id()).isEqualTo("kimi");
        assertThat(loaded.entries().get(0).credential()).isEqualTo("${MOONSHOT_API_KEY}");
        assertThat(loaded.lightweight()).isEqualTo("kimi");
        assertThat(store.save(config)).isNotNull();
        assertThat(Files.exists(file)).isTrue();
    }

    @Test
    void saveIsAtomicWithoutLeftoverTempFiles() {
        Path file = tempDir.resolve("model-config.json");
        ModelConfigStore store = new ModelConfigStore(file.toString());
        store.save(ModelConfigStore.PersistedConfig.empty());

        try (var files = Files.list(tempDir)) {
            assertThat(files.map(p -> p.getFileName().toString())).containsExactly("model-config.json");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void missingAndCorruptFilesFallBackToEmptyWithoutFabricatedEntries() throws Exception {
        ModelConfigStore missing = new ModelConfigStore(tempDir.resolve("absent.json").toString());
        assertThat(missing.load().entries()).isEmpty();

        Path corrupt = tempDir.resolve("corrupt.json");
        Files.writeString(corrupt, "{not-json");
        assertThat(new ModelConfigStore(corrupt.toString()).load().entries()).isEmpty();
    }
}

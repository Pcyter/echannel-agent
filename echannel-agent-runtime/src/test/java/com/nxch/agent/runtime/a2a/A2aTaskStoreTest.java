package com.nxch.agent.runtime.a2a;

import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务状态落盘：运行时重启后仍能按同一任务标识取回结果。
 */
class A2aTaskStoreTest {

    private A2aTask task() {
        return A2aTask.of("a2a-analyze-wf-1", "wf-1", "completed", "分析完成",
                Map.of(A2aProtocol.METADATA_ANALYSIS, Map.of("status", "COMPLETED", "summary", "分析完成")));
    }

    @Test
    @DisplayName("落盘后新实例按同一任务标识取回完成结果")
    void survivesRestart(@TempDir Path folder) {
        new A2aTaskStore(folder.toString()).save("a2a-analyze-wf-1", task());

        // 模拟运行时重启：新实例只有磁盘，没有进程内缓存
        A2aTaskStore restarted = new A2aTaskStore(folder.toString());
        assertThat(restarted.size()).isZero();
        assertThat(restarted.findCompleted("a2a-analyze-wf-1"))
                .isPresent()
                .get()
                .satisfies(loaded -> {
                    assertThat(loaded.status().state()).isEqualTo("completed");
                    assertThat(loaded.status().message().text()).isEqualTo("分析完成");
                    assertThat(A2aProtocol.analysisFromMetadata(loaded.metadata())).isNotNull();
                });
        assertThat(restarted.find("a2a-analyze-wf-1")).isPresent();
    }

    @Test
    @DisplayName("未配置落盘目录时只保留进程内缓存")
    void memoryOnlyWhenNoFolder(@TempDir Path folder) {
        A2aTaskStore memory = new A2aTaskStore();
        memory.save("task-1", task());

        assertThat(memory.findCompleted("task-1")).isPresent();
        assertThat(new A2aTaskStore(folder.toString()).find("task-1")).isEmpty();
    }

    @Test
    @DisplayName("beginTask 对同一任务标识只登记一次；进行中仅内存，终态落盘后可继续复用")
    void beginTaskDeduplicatesAndPersistsTerminal(@TempDir Path folder) {
        A2aTaskStore store = new A2aTaskStore(folder.toString());
        A2aTask working = A2aTask.of("a2a-analyze-wf-1", "wf-1", "working", "进行中", Map.of());

        assertThat(store.beginTask("a2a-analyze-wf-1", working)).isEmpty();
        A2aTask duplicate = A2aTask.of("a2a-analyze-wf-1", "wf-1", "working", "重复", Map.of());
        assertThat(store.beginTask("a2a-analyze-wf-1", duplicate))
                .isPresent()
                .get()
                .satisfies(existing -> assertThat(existing.status().message().text()).isEqualTo("进行中"));
        // 进行中任务不落盘：新实例读不到，不会留下永远 working 的磁盘记录
        assertThat(new A2aTaskStore(folder.toString()).find("a2a-analyze-wf-1")).isEmpty();

        store.save("a2a-analyze-wf-1", task());
        A2aTaskStore restarted = new A2aTaskStore(folder.toString());
        assertThat(restarted.beginTask("a2a-analyze-wf-1", working))
                .isPresent()
                .get()
                .satisfies(existing -> assertThat(existing.status().state()).isEqualTo("completed"));
        assertThat(restarted.findCompleted("a2a-analyze-wf-1")).isPresent();
    }

    @Test
    @DisplayName("failed 任务允许重新发起并替换为新的进行中任务")
    void failedTaskCanBeRetried(@TempDir Path folder) {
        A2aTaskStore store = new A2aTaskStore(folder.toString());
        store.save("a2a-analyze-wf-2", A2aTask.of("a2a-analyze-wf-2", "wf-2", "failed", "失败", Map.of()));

        A2aTask retry = A2aTask.of("a2a-analyze-wf-2", "wf-2", "working", "重试中", Map.of());
        assertThat(store.beginTask("a2a-analyze-wf-2", retry)).isEmpty();
        assertThat(store.find("a2a-analyze-wf-2"))
                .isPresent()
                .get()
                .satisfies(existing -> assertThat(existing.status().state()).isEqualTo("working"));
    }
}

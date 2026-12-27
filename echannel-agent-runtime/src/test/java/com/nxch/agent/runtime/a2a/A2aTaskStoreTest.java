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
}

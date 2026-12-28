package com.nxch.agent.runtime.a2a;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.common.trace.TraceContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A2A 任务状态存储：按任务标识关联流程上下文与当前状态。
 *
 * <p>任务标识即调用方传入的 {@code X-Task-Id} 或生成的任务 ID；同一任务的
 * {@code SendMessage} / {@code GetTask} 返回同一结果，保证幂等。</p>
 *
 * <p>配置 {@code agent.a2a.task-store-dir} 后，任务同时落盘：运行时重启后
 * 调用方仍能按同一确定性任务标识取回已完成结果，跨重启的「不重复委托」才真正成立；
 * 未配置时（如单测）只保留进程内缓存。</p>
 */
@Component
@Slf4j
public class A2aTaskStore {

    private static final int FILE_NAME_MAX = 120;

    private final Map<String, A2aTask> tasks = new ConcurrentHashMap<>();
    private final Path folder;
    private final ObjectMapper mapper = new ObjectMapper();

    /** 仅进程内缓存，供单测与无落盘需求的部署使用。 */
    public A2aTaskStore() {
        this.folder = null;
    }

    @Autowired
    public A2aTaskStore(@Value("${agent.a2a.task-store-dir:}") String dir) {
        this.folder = dir == null || dir.isBlank() ? null : Path.of(dir);
        if (this.folder != null) {
            try {
                Files.createDirectories(this.folder);
                log.info("A2A 任务状态落盘目录：{}", this.folder.toAbsolutePath());
            } catch (IOException e) {
                log.warn("A2A 任务状态目录创建失败，退化为进程内缓存 dir={}", this.folder, e);
            }
        }
    }

    public A2aTask save(String taskId, A2aTask task) {
        tasks.put(taskId, task);
        persist(taskId, task);
        return task;
    }

    public Optional<A2aTask> find(String taskId) {
        if (taskId == null) {
            return Optional.empty();
        }
        A2aTask cached = tasks.get(taskId);
        if (cached != null) {
            return Optional.of(cached);
        }
        return load(taskId);
    }

    /** 同任务重复 SendMessage 时复用既有结果，不重复执行运行时。 */
    public Optional<A2aTask> findCompleted(String taskId) {
        return find(taskId).filter(t -> "completed".equals(t.status().state())
                || "input-required".equals(t.status().state()));
    }

    /**
     * 原子登记进行中任务：同一任务标识已有非 failed 任务（进行中、已完成、等待输入、需授权）
     * 时直接返回既有任务，不重复发起分析；failed 任务允许重新发起并替换。
     *
     * <p>进行中状态只放进程内缓存，不落盘；终态仍由 {@link #save} 落盘。</p>
     *
     * @return 既有可复用任务；空表示登记成功，{@code inFlight} 已写入缓存
     */
    public synchronized Optional<A2aTask> beginTask(String taskId, A2aTask inFlight) {
        Optional<A2aTask> existing = find(taskId);
        if (existing.isPresent() && !isFailed(existing.get())) {
            return existing;
        }
        tasks.put(taskId, inFlight);
        return Optional.empty();
    }

    private static boolean isFailed(A2aTask task) {
        return task.status() != null && A2aProtocol.TASK_STATE_FAILED.equals(task.status().state());
    }

    public int size() {
        return tasks.size();
    }

    /** 构造关联当前追踪上下文的任务元数据。 */
    public static Map<String, Object> currentMetadata() {
        return Map.of(
                "userId", TraceContext.userId().orElse(""),
                "traceId", TraceContext.traceId().orElse(""),
                "taskId", TraceContext.taskId().orElse(""));
    }

    private void persist(String taskId, A2aTask task) {
        if (folder == null || task == null) {
            return;
        }
        try {
            Files.createDirectories(folder);
            mapper.writeValue(fileOf(taskId).toFile(),
                    new TaskSnapshot(task.id(), task.contextId(), task.status().state(),
                            task.status().message() == null ? "" : task.status().message().text(),
                            task.metadata()));
        } catch (IOException | RuntimeException e) {
            log.warn("A2A 任务状态落盘失败，仅保留进程内缓存 taskId={}", taskId, e);
        }
    }

    private Optional<A2aTask> load(String taskId) {
        if (folder == null) {
            return Optional.empty();
        }
        Path file = fileOf(taskId);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            TaskSnapshot snapshot = mapper.readValue(file.toFile(), TaskSnapshot.class);
            A2aTask task = A2aTask.of(snapshot.id(), snapshot.contextId(), snapshot.state(),
                    snapshot.text(), snapshot.metadata());
            tasks.put(taskId, task);
            return Optional.of(task);
        } catch (IOException | RuntimeException e) {
            log.warn("A2A 任务状态读取失败，按不存在处理 taskId={}", taskId, e);
            return Optional.empty();
        }
    }

    private Path fileOf(String taskId) {
        String name = taskId.replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.length() > FILE_NAME_MAX) {
            name = name.substring(0, FILE_NAME_MAX);
        }
        return folder.resolve(name + ".json");
    }

    /** 落盘格式：只存恢复所需的字段，避免把内部对象结构固化到磁盘。 */
    public record TaskSnapshot(String id, String contextId, String state, String text,
                               Map<String, Object> metadata) {
    }
}

package com.nxch.agent.runtime.a2a;

import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.guard.TraceContext;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A2A 任务状态存储：按任务标识关联流程上下文与当前状态。
 *
 * <p>任务标识即调用方传入的 {@code X-Task-Id} 或生成的任务 ID；
 * 同一任务的 {@code SendMessage} / {@code GetTask} 返回同一结果，保证幂等。</p>
 */
@Component
public class A2aTaskStore {

    private final Map<String, A2aTask> tasks = new ConcurrentHashMap<>();

    public A2aTask save(String taskId, A2aTask task) {
        tasks.put(taskId, task);
        return task;
    }

    public Optional<A2aTask> find(String taskId) {
        return Optional.ofNullable(taskId == null ? null : tasks.get(taskId));
    }

    /** 同任务重复 SendMessage 时复用既有结果，不重复执行运行时。 */
    public Optional<A2aTask> findCompleted(String taskId) {
        return find(taskId).filter(t -> "completed".equals(t.status().state())
                || "input-required".equals(t.status().state()));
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
}

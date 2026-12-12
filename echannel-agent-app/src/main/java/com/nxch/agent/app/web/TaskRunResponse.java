package com.nxch.agent.app.web;

import com.nxch.agent.app.p3.EvaluationResult;
import com.nxch.agent.app.p3.WorkerResult;

import java.util.List;

/**
 * 任务包执行响应。workers 直接序列化 WorkerResult，保留每 worker 的 evidence/confidence/actions。
 */
public record TaskRunResponse(
        String packageId,
        String summary,
        List<WorkerResult> workers,
        EvaluationResult evaluation,
        boolean degraded
) {
}

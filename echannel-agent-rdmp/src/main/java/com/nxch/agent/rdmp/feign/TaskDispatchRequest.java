package com.nxch.agent.rdmp.feign;

import java.util.List;

/**
 * FR-03-06 审批回调请求 DTO：JSON 结构与 app/core 的 TaskPackage 同构。
 *
 * <p>刻意不在 rdmp 内 import core.TaskPackage——编译零依赖基线（ADR-20261213-01）
 * 不变，Feign 只传 JSON。字段顺序/命名与 TaskPackage 保持一致即可。</p>
 */
public record TaskDispatchRequest(
        String packageId,
        String goal,
        List<WorkerSpec> workers,
        Acceptance acceptance,
        Expected expected
) {
    public record WorkerSpec(String role, List<String> tools) {
    }

    public record Acceptance(int maxRounds, boolean mustCiteSource, boolean evidenceRequired) {
    }

    public record Expected(List<String> rootCauseIn, List<String> evidenceMustContain, List<String> forbidden) {
    }
}

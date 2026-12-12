package com.nxch.agent.app.p3;

import java.util.List;

/**
 * 任务包判分结果。score 从 100 起扣；passed 要求达到阈值且无 forbidden 命中、必填项齐全。
 */
public record EvaluationResult(
        double score,
        boolean passed,
        List<String> hits,
        List<String> misses
) {

    public EvaluationResult {
        hits = hits == null ? List.of() : List.copyOf(hits);
        misses = misses == null ? List.of() : List.copyOf(misses);
    }
}

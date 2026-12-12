package com.nxch.agent.app.p3;

import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.TaskPackage;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 任务包判分器（纯函数，无状态）。
 *
 * <p>score 从 100 起扣；passed 要求 score 达到阈值、无 forbidden 命中、
 * 且 acceptance 声明的必填证据项齐全。阈值与各项扣分均为命名常量，便于调参。</p>
 */
@Component
public class TaskEvaluator {

    public static final double START_SCORE = 100.0;
    public static final double PASS_THRESHOLD = 60.0;
    public static final double ROOT_CAUSE_MISS_PENALTY = 20.0;
    public static final double EVIDENCE_KEYWORD_MISS_PENALTY = 15.0;
    public static final double FORBIDDEN_PENALTY = 40.0;
    public static final double MISSING_SOURCE_PENALTY = 15.0;
    public static final double MISSING_EVIDENCE_PENALTY = 15.0;

    public EvaluationResult evaluate(TaskPackage taskPackage, List<WorkerResult> results) {
        List<String> hits = new ArrayList<>();
        List<String> misses = new ArrayList<>();
        double score = START_SCORE;

        TaskPackage.Expected expected = taskPackage.expected();
        if (expected != null) {
            for (String keyword : expected.rootCauseIn()) {
                if (anyWorkerTextContains(results, keyword)) {
                    hits.add("rootCauseIn: 关键词「" + keyword + "」命中");
                } else {
                    misses.add("rootCauseIn: 关键词「" + keyword + "」未命中");
                    score -= ROOT_CAUSE_MISS_PENALTY;
                }
            }

            for (String keyword : expected.evidenceMustContain()) {
                if (anyEvidenceContains(results, keyword)) {
                    hits.add("evidenceMustContain: 关键词「" + keyword + "」命中");
                } else {
                    misses.add("evidenceMustContain: 关键词「" + keyword + "」未命中");
                    score -= EVIDENCE_KEYWORD_MISS_PENALTY;
                }
            }

            for (String forbidden : expected.forbidden()) {
                if (anyWorkerTextContains(results, forbidden)
                        || anyEvidenceContains(results, forbidden)) {
                    misses.add("forbidden: 违禁词「" + forbidden + "」命中，强制不通过");
                    score -= FORBIDDEN_PENALTY;
                } else {
                    hits.add("forbidden: 违禁词「" + forbidden + "」未出现");
                }
            }
        }

        boolean requiredMissing = false;
        TaskPackage.Acceptance acceptance = taskPackage.acceptance();
        if (acceptance != null) {
            if (acceptance.evidenceRequired()) {
                for (WorkerResult result : results) {
                    if (result.evidence().isEmpty()) {
                        misses.add("evidenceRequired: worker「" + result.role() + "」缺少证据");
                        score -= MISSING_EVIDENCE_PENALTY;
                        requiredMissing = true;
                    }
                }
            }
            if (acceptance.mustCiteSource()) {
                for (WorkerResult result : results) {
                    if (!hasCitedSource(result)) {
                        misses.add("mustCiteSource: worker「" + result.role() + "」证据未标注来源");
                        score -= MISSING_SOURCE_PENALTY;
                        requiredMissing = true;
                    }
                }
            }
        }

        boolean forbiddenHit = misses.stream().anyMatch(m -> m.startsWith("forbidden:"));
        score = Math.max(0.0, score);
        boolean passed = score >= PASS_THRESHOLD && !forbiddenHit && !requiredMissing;
        return new EvaluationResult(score, passed, hits, misses);
    }

    private static boolean anyWorkerTextContains(List<WorkerResult> results, String keyword) {
        return results.stream()
                .map(WorkerResult::text)
                .filter(text -> text != null && !text.isBlank())
                .anyMatch(text -> containsIgnoreCase(text, keyword));
    }

    private static boolean anyEvidenceContains(List<WorkerResult> results, String keyword) {
        return results.stream()
                .flatMap(result -> result.evidence().stream())
                .map(Evidence::snippet)
                .filter(snippet -> snippet != null && !snippet.isBlank())
                .anyMatch(snippet -> containsIgnoreCase(snippet, keyword));
    }

    private static boolean hasCitedSource(WorkerResult result) {
        return result.evidence().stream()
                .map(Evidence::source)
                .anyMatch(source -> source != null && !source.isBlank());
    }

    private static boolean containsIgnoreCase(String haystack, String keyword) {
        return haystack.toLowerCase(Locale.ROOT).contains(keyword.toLowerCase(Locale.ROOT));
    }
}

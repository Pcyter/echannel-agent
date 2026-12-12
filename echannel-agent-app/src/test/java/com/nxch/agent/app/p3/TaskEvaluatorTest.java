package com.nxch.agent.app.p3;

import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.TaskPackage;
import com.nxch.agent.core.runtime.Usage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TaskEvaluatorTest {

    private final TaskEvaluator evaluator = new TaskEvaluator();

    private static TaskPackage taskPackage(TaskPackage.Expected expected,
                                           TaskPackage.Acceptance acceptance) {
        return new TaskPackage("pkg-1", "排查登录失败根因",
                List.of(new TaskPackage.WorkerSpec("log-analyst", List.of())),
                acceptance, expected);
    }

    private static WorkerResult worker(String text, String evidenceSnippet,
                                       String evidenceSource) {
        List<Evidence> evidence = evidenceSnippet == null
                ? List.of()
                : List.of(new Evidence(evidenceSource == null ? "" : evidenceSource,
                        12, "2026-12-12T10:00:00Z", evidenceSnippet, true));
        return new WorkerResult("log-analyst", text, Usage.unavailable(),
                false, null, evidence, Confidence.HIGH, List.of());
    }

    @Test
    void allHitShouldPassWithFullScore() {
        TaskPackage pkg = taskPackage(
                new TaskPackage.Expected(
                        List.of("连接池耗尽"),
                        List.of("connection pool exhausted"),
                        List.of("secret_key")),
                new TaskPackage.Acceptance(4, true, true));

        EvaluationResult result = evaluator.evaluate(pkg,
                List.of(worker("根因是连接池耗尽导致登录失败",
                        "log: connection pool exhausted at 10:00", "app.log")));

        assertThat(result.score()).isEqualTo(100.0);
        assertThat(result.passed()).isTrue();
        assertThat(result.hits()).hasSize(3);
        assertThat(result.misses()).isEmpty();
    }

    @Test
    void partialMissShouldReduceScoreAndMayStillPass() {
        TaskPackage pkg = taskPackage(
                new TaskPackage.Expected(
                        List.of("连接池耗尽"),
                        List.of("timeout"),
                        List.of()),
                new TaskPackage.Acceptance(4, false, false));

        EvaluationResult result = evaluator.evaluate(pkg,
                List.of(worker("根因是连接池耗尽", null, null)));

        assertThat(result.score()).isEqualTo(100.0
                - TaskEvaluator.EVIDENCE_KEYWORD_MISS_PENALTY);
        assertThat(result.passed()).isTrue();
        assertThat(result.misses()).hasSize(1);
    }

    @Test
    void forbiddenHitShouldForceFailEvenWithHighScore() {
        TaskPackage pkg = taskPackage(
                new TaskPackage.Expected(
                        List.of("连接池耗尽"),
                        List.of(),
                        List.of("password", "账号密码")),
                new TaskPackage.Acceptance(4, false, false));

        EvaluationResult result = evaluator.evaluate(pkg,
                List.of(worker("根因是连接池耗尽，疑似账号密码泄露",
                        "log contains password", "app.log")));

        assertThat(result.passed()).isFalse();
        assertThat(result.misses()).anyMatch(m -> m.startsWith("forbidden:"));
    }

    @Test
    void requiredEvidenceMissingShouldFail() {
        TaskPackage pkg = taskPackage(
                new TaskPackage.Expected(null, null, null),
                new TaskPackage.Acceptance(4, true, true));

        EvaluationResult result = evaluator.evaluate(pkg,
                List.of(worker("根因是连接池耗尽", null, null)));

        assertThat(result.passed()).isFalse();
        assertThat(result.score()).isEqualTo(100.0
                - TaskEvaluator.MISSING_EVIDENCE_PENALTY
                - TaskEvaluator.MISSING_SOURCE_PENALTY);
        assertThat(result.misses()).anyMatch(m -> m.startsWith("evidenceRequired:"))
                .anyMatch(m -> m.startsWith("mustCiteSource:"));
    }
}

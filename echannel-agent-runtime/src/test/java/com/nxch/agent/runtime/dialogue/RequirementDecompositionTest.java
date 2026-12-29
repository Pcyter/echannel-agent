package com.nxch.agent.runtime.dialogue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.runtime.dialogue.RequirementDecompositionService.DecompositionOutcome;
import com.nxch.agent.runtime.dialogue.RequirementDecompositionService.RequirementDecomposition;
import com.nxch.agent.runtime.dialogue.RequirementDecompositionService.RequirementDecomposition.CrossCutting;
import com.nxch.agent.runtime.dialogue.RequirementDecompositionService.RequirementDecomposition.Item;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 解构 JSON 契约：字段完整、可序列化，且不含内部实现标识。 */
class RequirementDecompositionTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void decompositionRoundTripsAllContractFields() throws Exception {
        RequirementDecomposition decomposition = new RequirementDecomposition(
                "两条需求聚焦登录稳定性",
                List.of(new Item("REQ-20261229-0001", "登录失败重试", "提升登录成功率",
                        List.of("增加重试策略"), List.of("失败 3 次内可恢复"),
                        List.of("重试风暴"), List.of("认证服务"))),
                new CrossCutting(List.of("登录稳定性"), List.of("依赖认证改造"),
                        List.of("先确认限流阈值")));

        String json = mapper.writeValueAsString(decomposition);
        assertThat(json).contains("summary", "items", "reqCode", "title", "objective",
                "subtasks", "acceptanceCriteria", "risks", "impactScope",
                "crossCutting", "themes", "dependencies", "suggestedNextSteps");
        assertThat(json).doesNotContain("skipReason", "degradeReason", "traceId", "model");

        RequirementDecomposition parsed = mapper.readValue(json, RequirementDecomposition.class);
        assertThat(parsed.summary()).isEqualTo(decomposition.summary());
        assertThat(parsed.items()).hasSize(1);
        assertThat(parsed.items().getFirst().reqCode()).isEqualTo("REQ-20261229-0001");
        assertThat(parsed.items().getFirst().acceptanceCriteria()).containsExactly("失败 3 次内可恢复");
        assertThat(parsed.crossCutting().suggestedNextSteps()).containsExactly("先确认限流阈值");
    }

    @Test
    void ignoredUnknownFieldsDoNotLeakIntoOutput() throws Exception {
        String raw = """
                {"summary":"概述","unknownInternal":"secret","items":[],
                 "crossCutting":{"themes":[],"dependencies":[],"suggestedNextSteps":[]}}
                """;
        RequirementDecomposition parsed = mapper.readValue(raw, RequirementDecomposition.class);
        String serialized = mapper.writeValueAsString(parsed);
        assertThat(serialized).doesNotContain("unknownInternal", "secret");
    }

    @Test
    void skippedOutcomeKeepsReasonOutOfUserJson() throws Exception {
        DecompositionOutcome outcome = DecompositionOutcome.skipped("ModelInvocationException: timeout", 2);
        assertThat(outcome.succeeded()).isFalse();
        assertThat(outcome.decomposition()).isNull();
        assertThat(outcome.skipReason()).contains("timeout");
        assertThat(mapper.writeValueAsString(outcome.decomposition())).isEqualTo("null");
    }
}

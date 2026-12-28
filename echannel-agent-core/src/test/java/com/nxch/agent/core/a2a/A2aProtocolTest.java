package com.nxch.agent.core.a2a;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.core.a2a.A2aProtocol.A2aMessage;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.a2a.A2aProtocol.Part;
import com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A2A 1.0 协议契约：既有消息格式兼容与结构化分析产物序列化。
 */
class A2aProtocolTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("既有 A2A 消息与任务契约序列化兼容")
    void legacyMessageContractRoundTrip() throws Exception {
        A2aTask task = A2aTask.of("task-1", "ctx-1", "completed", "已收到", Map.of("traceId", "trace-1"));

        String json = mapper.writeValueAsString(task);
        A2aTask decoded = mapper.readValue(json, A2aTask.class);

        assertThat(decoded.id()).isEqualTo("task-1");
        assertThat(decoded.status().state()).isEqualTo("completed");
        assertThat(decoded.status().message().text()).isEqualTo("已收到");
        assertThat(decoded.metadata()).containsEntry("traceId", "trace-1");
        assertThat(new A2aMessage("user", "m1", List.of(Part.text("你好"))).text()).isEqualTo("你好");
    }

    @Test
    @DisplayName("结构化分析产物经 JSON 往返后可从任务 metadata 还原")
    void requirementAnalysisRoundTrip() throws Exception {
        RequirementAnalysis analysis = new RequirementAnalysis(
                "COMPLETED", "建议按对账口径补充需求描述", List.of("缺少对账周期"),
                List.of("明确对账字段"), "a2a-analyze-wf-1");

        A2aTask task = A2aTask.of("a2a-analyze-wf-1", "wf-1", "completed",
                "建议按对账口径补充需求描述", A2aProtocol.analysisMetadata(analysis));

        // 跨进程 JSON-RPC 反序列化后 result 为 Map，metadata.analysis 亦为 Map
        Map<?, ?> decoded = mapper.readValue(mapper.writeValueAsString(task), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> metadata = (Map<String, Object>) decoded.get("metadata");
        RequirementAnalysis restored = A2aProtocol.analysisFromMetadata(metadata);

        assertThat(restored).isNotNull();
        assertThat(restored.status()).isEqualTo("COMPLETED");
        assertThat(restored.summary()).isEqualTo("建议按对账口径补充需求描述");
        assertThat(restored.risks()).containsExactly("缺少对账周期");
        assertThat(restored.suggestions()).containsExactly("明确对账字段");
        assertThat(restored.taskId()).isEqualTo("a2a-analyze-wf-1");
    }

    @Test
    @DisplayName("委托参数键与技能常量保持 A2A 1.0 契约")
    void delegationConstants() {
        assertThat(A2aProtocol.SKILL_REQUIREMENT_ANALYSIS).isEqualTo("requirement_analysis");
        assertThat(A2aProtocol.PARAM_ANALYSIS_MODE).isEqualTo("analysisMode");
        assertThat(A2aProtocol.PARAM_REQUIREMENT_TITLE).isEqualTo("requirementTitle");
        assertThat(A2aProtocol.analysisFromMetadata(Map.of())).isNull();
        assertThat(A2aProtocol.analysisFromMetadata(Map.of(A2aProtocol.METADATA_ANALYSIS,
                Map.of("status", "COMPLETED")))).isNull();
        assertThat(A2aProtocol.TASK_STATE_WORKING).isEqualTo("working");
        assertThat(A2aProtocol.TASK_STATE_COMPLETED).isEqualTo("completed");
        assertThat(A2aProtocol.TASK_STATE_INPUT_REQUIRED).isEqualTo("input-required");
        assertThat(A2aProtocol.TASK_STATE_FAILED).isEqualTo("failed");
        assertThat(A2aProtocol.TASK_STATE_AUTH_REQUIRED).isEqualTo("auth-required");
    }
}

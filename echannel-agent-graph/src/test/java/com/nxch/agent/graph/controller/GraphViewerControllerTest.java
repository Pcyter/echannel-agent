package com.nxch.agent.graph.controller;

import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.nxch.agent.graph.dto.WorkflowDtos.GraphDiagram;
import com.nxch.agent.graph.dto.WorkflowDtos.GraphTraceStep;
import com.nxch.agent.graph.workflow.GraphViewQuery;
import com.nxch.agent.graph.workflow.RequirementApprovalGraph;
import com.nxch.agent.graph.workflow.RequirementWorkflowTools;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 流程视图只读接口的 HTTP 契约：统一信封、空轨迹、失败降级与 traceId 透传。
 */
class GraphViewerControllerTest {

    static class StubTools implements RequirementWorkflowTools {
        @Override
        public List<String> findSimilarRequirements(String title) {
            return List.of();
        }

        @Override
        public PersistedRequirement persistRequirement(PersistCommand command) {
            return new PersistedRequirement("REQ-" + command.workflowId());
        }
    }

    private RequirementApprovalGraph graph() throws Exception {
        return new RequirementApprovalGraph(new StubTools(), MemorySaver.builder().build());
    }

    private MockMvc mvc(GraphViewQuery query) {
        return MockMvcBuilders.standaloneSetup(new GraphViewerController(query))
                .defaultResponseCharacterEncoding(StandardCharsets.UTF_8)
                .build();
    }

    private MockMvc mvc() throws Exception {
        return mvc(new GraphViewQuery(graph()));
    }

    @Test
    void diagramReturnsEnvelopeWithMermaidContent() throws Exception {
        mvc().perform(get("/api/v1/workflows/debug/diagram").param("type", "mermaid")
                        .header("X-Trace-Id", "trace-diagram"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.type").value("mermaid"))
                .andExpect(jsonPath("$.data.content").isNotEmpty())
                .andExpect(jsonPath("$.traceId").value("trace-diagram"));
    }

    @Test
    void diagramSupportsPlantuml() throws Exception {
        mvc().perform(get("/api/v1/workflows/debug/diagram").param("type", "plantuml"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.type").value("plantuml"));
    }

    @Test
    void traceOfUnknownWorkflowReturnsEmptyArray() throws Exception {
        mvc().perform(get("/api/v1/workflows/debug/trace/wf-unknown")
                        .header("X-Trace-Id", "trace-empty"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.traceId").value("trace-empty"));
    }

    @Test
    void diagramFailureIsReadableAndDoesNotLeakException() throws Exception {
        GraphViewQuery broken = new GraphViewQuery(graph()) {
            @Override
            public GraphDiagram diagram(String type) {
                throw new IllegalStateException("boom-internal");
            }
        };

        mvc(broken).perform(get("/api/v1/workflows/debug/diagram")
                        .header("X-Trace-Id", "trace-boom"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(GraphViewerController.CODE_DIAGRAM_UNAVAILABLE))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.traceId").value("trace-boom"))
                .andExpect(content().string(containsString("暂不可用")))
                .andExpect(content().string(not(containsString("Exception"))))
                .andExpect(content().string(not(containsString("IllegalState"))))
                .andExpect(content().string(not(containsString("boom-internal"))));
    }

    @Test
    void traceFailureIsReadableAndDoesNotLeakException() throws Exception {
        GraphViewQuery broken = new GraphViewQuery(graph()) {
            @Override
            public List<GraphTraceStep> trace(String workflowId) {
                throw new IllegalStateException("boom-internal");
            }
        };

        mvc(broken).perform(get("/api/v1/workflows/debug/trace/wf-boom")
                        .header("X-Trace-Id", "trace-boom-2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(GraphViewerController.CODE_TRACE_UNAVAILABLE))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.traceId").value("trace-boom-2"))
                .andExpect(content().string(containsString("暂不可用")))
                .andExpect(content().string(not(containsString("Exception"))))
                .andExpect(content().string(not(containsString("IllegalState"))));
    }

    @Test
    void traceIdFallsBackToDashWhenHeaderMissing() throws Exception {
        mvc().perform(get("/api/v1/workflows/debug/diagram"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traceId").value("-"));
    }
}

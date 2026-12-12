package com.nxch.agent.app.p3;

import com.nxch.agent.app.config.AgentProperties;
import com.nxch.agent.app.web.GlobalExceptionHandler;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRuntime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TaskControllerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        AgentRuntime stubRuntime = (request, ctx) ->
                AgentReply.degraded("task-1", "stub reply", "test");
        TaskRunner taskRunner = new TaskRunner(
                new SupervisorAgent(new WorkerAgent(stubRuntime), new TaskEvaluator()));
        TaskController controller = new TaskController(taskRunner, new AgentProperties());
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void runTaskPackageShouldReturnEvaluationAndEvidence() throws Exception {
        String payload = """
                {
                  "packageId": "pkg-controller-1",
                  "goal": "排查登录失败根因",
                  "workers": [
                    { "role": "log-analyst", "tools": [] },
                    { "role": "config-reviewer", "tools": [] }
                  ],
                  "acceptance": { "maxRounds": 2, "mustCiteSource": false, "evidenceRequired": false },
                  "expected": {
                    "rootCauseIn": ["连接池"],
                    "evidenceMustContain": [],
                    "forbidden": ["secret_key"]
                  }
                }
                """;

        mockMvc.perform(post("/api/v1/tasks/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.packageId").value("pkg-controller-1"))
                .andExpect(jsonPath("$.data.workers.length()").value(2))
                .andExpect(jsonPath("$.data.evaluation").exists())
                .andExpect(jsonPath("$.data.evaluation.score").exists())
                .andExpect(jsonPath("$.data.evaluation.passed").exists());
    }

    @Test
    void blankPackageIdShouldReturnBadRequest() throws Exception {
        String payload = """
                {
                  "packageId": "  ",
                  "goal": "goal",
                  "workers": [
                    { "role": "log-analyst", "tools": [] }
                  ],
                  "acceptance": null,
                  "expected": null
                }
                """;

        mockMvc.perform(post("/api/v1/tasks/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }
}

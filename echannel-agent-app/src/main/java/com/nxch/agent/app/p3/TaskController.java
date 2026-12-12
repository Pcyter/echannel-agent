package com.nxch.agent.app.p3;

import com.nxch.agent.app.config.AgentProperties;
import com.nxch.agent.app.web.ApiResponse;
import com.nxch.agent.app.web.TaskRunResponse;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.TaskPackage;
import com.nxch.agent.core.tool.ToolContext;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * P3 任务包执行入口。任务包是可回放载体，直接以 JSON 入参，不写 SessionStore。
 */
@RestController
@RequestMapping("/api/v1")
public class TaskController {

    private final TaskRunner taskRunner;
    private final AgentProperties properties;

    public TaskController(TaskRunner taskRunner, AgentProperties properties) {
        this.taskRunner = taskRunner;
        this.properties = properties;
    }

    @PostMapping("/tasks/run")
    public ApiResponse<TaskRunResponse> run(@RequestBody TaskPackage taskPackage) {
        String traceId = TraceContext.traceIdOr("-");
        String taskId = TraceContext.taskId().orElse("-");
        String userId = TraceContext.userId().orElse("anonymous");

        ToolContext context = new ToolContext(
                userId, "nxch", List.of("operator"),
                properties.getEnv(), taskPackage.packageId(), taskId, traceId);

        SupervisorResult result = taskRunner.run(taskPackage, context);
        TaskRunResponse response = new TaskRunResponse(
                result.packageId(), result.summary(), result.workers(),
                result.evaluation(), result.degraded());
        return ApiResponse.ok(response);
    }
}

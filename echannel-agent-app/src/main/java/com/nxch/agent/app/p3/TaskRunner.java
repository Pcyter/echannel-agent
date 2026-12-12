package com.nxch.agent.app.p3;

import com.nxch.agent.core.runtime.TaskPackage;
import com.nxch.agent.core.tool.ToolContext;
import org.springframework.stereotype.Component;

/**
 * 任务包执行入口。P3 的协同能力通过该入口验证，与具体业务解耦。
 */
@Component
public class TaskRunner {

    private final SupervisorAgent supervisorAgent;

    public TaskRunner(SupervisorAgent supervisorAgent) {
        this.supervisorAgent = supervisorAgent;
    }

    public SupervisorResult run(TaskPackage taskPackage, ToolContext context) {
        if (taskPackage.packageId() == null || taskPackage.packageId().isBlank()) {
            throw new IllegalArgumentException("任务包 packageId 不能为空");
        }
        if (taskPackage.goal() == null || taskPackage.goal().isBlank()) {
            throw new IllegalArgumentException("任务包 goal 不能为空");
        }
        if (taskPackage.workers().isEmpty()) {
            throw new IllegalArgumentException("任务包至少需要一个子 Agent");
        }
        return supervisorAgent.execute(taskPackage, context);
    }
}

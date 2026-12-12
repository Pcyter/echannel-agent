package com.nxch.agent.app.p3;

import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.TaskPackage;
import com.nxch.agent.core.tool.ToolContext;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 子 Agent。只做「按角色执行一次任务」，工具范围由任务包声明，越权由 ToolRegistry 拦截。
 * 推理轮次由任务包 acceptance.maxRounds 声明，缺省回落 DEFAULT_MAX_ROUNDS。
 */
@Component
public class WorkerAgent {

    private final AgentRuntime agentRuntime;

    public WorkerAgent(AgentRuntime agentRuntime) {
        this.agentRuntime = agentRuntime;
    }

    public WorkerResult execute(TaskPackage.WorkerSpec spec, ToolContext context, TaskPackage taskPackage) {
        int maxRounds = resolveMaxRounds(taskPackage);
        AgentRequest request = new AgentRequest(
                context.sessionId(),
                "[" + spec.role() + "] " + taskPackage.goal(),
                spec.tools(),
                Map.of("role", spec.role()),
                maxRounds);

        AgentReply reply = agentRuntime.invoke(request, context);
        return new WorkerResult(spec.role(), reply.text(), reply.usage(),
                reply.degraded(), reply.degradeReason(),
                reply.evidence(), reply.confidence(), reply.actions());
    }

    private static int resolveMaxRounds(TaskPackage taskPackage) {
        TaskPackage.Acceptance acceptance = taskPackage.acceptance();
        if (acceptance == null || acceptance.maxRounds() <= 0) {
            return AgentRequest.DEFAULT_MAX_ROUNDS;
        }
        return acceptance.maxRounds();
    }
}

package com.nxch.agent.app.monolith;

import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.HttpJsonRpcA2aClient;
import com.nxch.agent.graph.workflow.RdmpRequirementWorkflowTools;
import com.nxch.agent.graph.workflow.RequirementWorkflowTools;
import com.nxch.agent.runtime.rdmp.HttpRdmpClient;
import com.nxch.agent.runtime.rdmp.RdmpClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 单体回退开关：{@code agent.monolith.inprocess=false} 时装配 HTTP 客户端，上下文仍可启动。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "agent.monolith.inprocess=false",
        "agent.workflow-tools.mode=inprocess",
        "graph.checkpoint.type=memory",
        "agent.a2a.task-store-dir="
})
@ActiveProfiles("local")
class MonolithHttpFallbackContextTest {

    @Autowired
    ApplicationContext context;

    @Test
    @DisplayName("回退 HTTP：RDMP 客户端、A2A 客户端与工作流工具均使用 HTTP 实现，入口过滤链保留")
    void inProcessDisabledFallsBackToHttpBeans() {
        assertThat(context.getBean(MonolithEntryFilter.class)).isNotNull();
        assertThat(context.getBean(RdmpClient.class)).isInstanceOf(HttpRdmpClient.class);
        assertThat(context.getBean(A2aClient.class)).isInstanceOf(HttpJsonRpcA2aClient.class);
        assertThat(context.getBean(RequirementWorkflowTools.class))
                .isInstanceOf(RdmpRequirementWorkflowTools.class);
        assertThat(context.getBean(MonolithHttpFallbackConfig.class)).isNotNull();
    }
}

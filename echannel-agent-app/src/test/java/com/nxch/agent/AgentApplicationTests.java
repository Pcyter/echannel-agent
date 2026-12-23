package com.nxch.agent;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.nxch.agent.core.guard.Gatekeeper;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.model.ModelGateway;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class AgentApplicationTests {

    @Autowired
    private ModelGateway modelGateway;

    @Autowired
    private ToolRegistry toolRegistry;

    @Autowired
    private Gatekeeper gatekeeper;

    @Test
    void contextLoadsWithMockProvider() {
        assertThat(modelGateway).isNotNull();
        // 需求三项 + 运维两项；项目三项工具已下线
        assertThat(toolRegistry.size()).isEqualTo(5);
        assertThat(toolRegistry.names()).contains(
                "rdmp_requirement_create", "rdmp_requirement_approve", "rdmp_requirement_query");
        assertThat(toolRegistry.names()).doesNotContain(
                "rdmp_project_create", "rdmp_project_query", "rdmp_project_archive");
        assertThat(gatekeeper).isNotNull();
    }
}

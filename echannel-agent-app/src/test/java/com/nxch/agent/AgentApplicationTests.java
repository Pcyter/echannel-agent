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
        assertThat(toolRegistry.size()).isEqualTo(2);
        assertThat(gatekeeper).isNotNull();
    }
}

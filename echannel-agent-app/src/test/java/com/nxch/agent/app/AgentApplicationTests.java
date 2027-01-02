package com.nxch.agent.app;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.nxch.agent.core.guard.Gatekeeper;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.runtime.config.RdmpProperties;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class AgentApplicationTests {

    @Autowired
    private ModelGateway modelGateway;

    @Autowired
    private ToolRegistry toolRegistry;

    @Autowired
    private Gatekeeper gatekeeper;

    @Autowired
    private RdmpProperties rdmpProperties;

    @Test
    void contextLoadsWithMockProvider() {
        assertThat(modelGateway).isNotNull();
        // 需求四项（查询/新建/审批/驳回）+ 运维两项
        assertThat(toolRegistry.size()).isEqualTo(6);
        assertThat(toolRegistry.names()).contains(
                "rdmp_requirement_create", "rdmp_requirement_approve", "rdmp_requirement_query",
                "rdmp_requirement_reject");
        assertThat(gatekeeper).isNotNull();
        // app 自有 application.yml 遮蔽 runtime 配置时，RDMP 内部凭证仍须有可用默认值
        assertThat(rdmpProperties.getInternalToken()).isNotBlank();
    }
}

package com.nxch.agent.runtime.config;

import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.runtime.dialogue.AgentScopeModelAdapter;
import com.nxch.agent.runtime.dialogue.HarnessAgentFactory;
import com.nxch.agent.runtime.dialogue.HarnessWorkspaceSeed;
import com.nxch.agent.runtime.session.SessionBackedAgentStateStore;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.DistributedStore;
import io.agentscope.harness.agent.HarnessAgent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务 5.2：分布式开关只影响状态来源，不放宽写授权。
 *
 * <p>用桩 {@link DistributedStore} 验证工厂在 {@code distributed-enabled=true} 时把分布式
 * 状态/快照/执行锁注入 HarnessAgent，且权限上下文与单机模式完全一致（写工具仍默认拒绝）。
 * 真实 Redis 跨副本恢复由集成环境验证，本测试不要求 Redis 可用。</p>
 */
class HarnessDistributedAssemblyTest {

    @Test
    void distributedStoreIsInjectedWithoutRelaxingPermissions(@TempDir Path temp) {
        InMemorySessionStore local = new InMemorySessionStore(120);
        AgentStateStore stubState = new SessionBackedAgentStateStore(local);
        DistributedStore stub = org.mockito.Mockito.mock(DistributedStore.class);
        org.mockito.Mockito.when(stub.agentStateStore()).thenReturn(stubState);
        org.mockito.Mockito.when(stub.baseStore()).thenReturn(
                org.mockito.Mockito.mock(
                        io.agentscope.harness.agent.filesystem.remote.store.BaseStore.class));

        AgentProperties props = distributedProps(temp);
        HarnessAgentFactory factory = new HarnessAgentFactory(
                props, new SessionBackedAgentStateStore(new InMemorySessionStore(120)),
                new HarnessWorkspaceSeed(props), stub);

        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter(
                (m, o) -> ModelResponse.ok("{}", 0, 0, "stub"), "mock", 1024);
        HarnessAgent agent = factory.create(adapter, new Toolkit(), "sys", Set.of(), 4, "u1", "s1");
        try {
            assertThat(agent.getDistributedStore()).isSameAs(stub);

            var permissions = agent.getDelegate().getPermissionContext();
            assertThat(permissions.getDenyRules().get("rdmp_requirement_create")).isNotNull();
            assertThat(permissions.getDenyRules().get("rdmp_requirement_approve")).isNotNull();
            assertThat(permissions.getDenyRules().get("rdmp_requirement_reject")).isNotNull();
        } finally {
            agent.close();
        }
    }

    private static AgentProperties distributedProps(Path workspace) {
        AgentProperties base = AgentProperties.testDefaults();
        AgentProperties.Harness h = base.harness();
        return new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                base.dialogue(), base.decomposition(),
                new AgentProperties.Harness(h.mode(), workspace.toString(), h.planModeEnabled(),
                        h.taskListEnabled(), h.compactionTriggerMessages(), h.compactionKeepMessages(),
                        h.toolResultEvictionChars(), h.sandboxImage(), h.sandboxIsolationScope(),
                        h.sandboxTimeoutSeconds(), "nxch:agent:state:", h.snapshotKeyPrefix(),
                        h.executionGuardKeyPrefix(), false, h.memoryHooksEnabled(), true));
    }
}

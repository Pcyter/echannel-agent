package com.nxch.agent.core.model;

import com.nxch.agent.core.guard.DefaultDataClassifier;
import com.nxch.agent.core.guard.DefaultGatekeeper;
import com.nxch.agent.core.guard.DefaultMasker;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 单通道兼容与多通道路由装配分流。 */
class ModelGatewayConfigTest {

    private final ModelGatewayConfig config = new ModelGatewayConfig();
    private final DefaultGatekeeper gatekeeper = new DefaultGatekeeper(
            new DefaultDataClassifier("L1"), new DefaultMasker(), 32768);

    @Test
    void disabledRoutingKeepsSingleGuardedChannel() {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        ModelGateway gateway = config.modelGateway(new StubRaw("stub"), gatekeeper, event -> { },
                beans.getBeanProvider(ModelRegistry.class));

        assertThat(gateway).isInstanceOf(GuardedModelGateway.class);
        assertThat(gateway.supportsMultimodal()).isFalse();
    }

    @Test
    void enabledRoutingUsesRegistrySnapshot() {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        ModelRegistry registry = new ModelRegistry(new ModelConfigStore("unused.json"),
                gatekeeper, event -> { }, ModelRegistry.RoutingDefaults.of());
        registry.reload();
        beans.registerSingleton("modelRegistry", registry);

        ModelGateway gateway = config.modelGateway(new StubRaw("stub"), gatekeeper, event -> { },
                beans.getBeanProvider(ModelRegistry.class));

        assertThat(gateway).isInstanceOf(RoutingModelGateway.class);
        assertThat(gateway.supportsMultimodal()).isTrue();
    }

    @Test
    void zhipuProfileReusesGenericOpenAiCompatibleAdapter() {
        RawModelGateway raw = config.zhipuRawModelGateway("https://open.bigmodel.cn/api/paas/v4",
                "sk-test", "glm-4.7-flash", 3000L, 60000L);
        assertThat(raw).isInstanceOf(OpenAiCompatibleRawModelGateway.class);
        assertThat(raw.provider()).isEqualTo("zhipu");
        assertThat(raw.supportsMultimodal()).isFalse();
    }

    private record StubRaw(String id) implements RawModelGateway {
        @Override
        public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
            return ModelResponse.ok("ok", 1, 1, id);
        }

        @Override
        public String provider() {
            return id;
        }
    }
}

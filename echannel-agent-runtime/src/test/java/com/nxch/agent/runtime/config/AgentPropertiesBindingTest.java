package com.nxch.agent.runtime.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** newland profile 的输出上限必须压过缺省值，否则思维链会吃光 1024 的预算。 */
class AgentPropertiesBindingTest {

    private static AgentProperties bind(String location) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application-newland", new ClassPathResource(location));
        sources.forEach(source -> environment.getPropertySources().addFirst(source));
        return Binder.get(environment).bind("agent", Bindable.of(AgentProperties.class)).get();
    }

    @Test
    void newlandProfileRaisesOutputLimitForThinkingModel() throws IOException {
        AgentProperties properties = bind("application-newland.yml");

        assertThat(properties.env()).isEqualTo("beta");
        assertThat(properties.model().provider()).isEqualTo("newland");
        assertThat(properties.model().maxTokens()).isEqualTo(4096);
        assertThat(properties.model().newland().retryMaxTokens()).isEqualTo(8192);
        assertThat(properties.dialogue().timeoutSeconds()).isEqualTo(180);
        assertThat(properties.model().dashscope().model()).isEqualTo("qwen-plus");
        assertThat(properties.session().store()).isEqualTo("memory");
    }

    @Test
    void defaultsKeepOtherProvidersUnchanged() {
        AgentProperties properties = AgentProperties.defaults();

        assertThat(properties.env()).isEqualTo("local");
        assertThat(properties.model().provider()).isEqualTo("mock");
        assertThat(properties.model().maxTokens()).isEqualTo(1024);
        assertThat(properties.model().newland().retryMaxTokens()).isEqualTo(8192);
        assertThat(properties.model().newland().timeoutMs()).isEqualTo(3_000_000L);
        assertThat(properties.dialogue().timeoutSeconds()).isEqualTo(180);
        assertThat(properties.guard().defaultClass()).isEqualTo("L1");
        assertThat(properties.guard().maxPayloadBytes()).isEqualTo(32768);
    }

    @Test
    void dialogueTimeoutIsClampedToSafeRange() {
        assertThat(new AgentProperties.Dialogue(10, 5, null, null).effectiveTimeoutSeconds()).isEqualTo(30);
        assertThat(new AgentProperties.Dialogue(10, 9999, null, null).effectiveTimeoutSeconds()).isEqualTo(600);
        assertThat(new AgentProperties.Dialogue(10, 180, null, null).effectiveTimeoutSeconds()).isEqualTo(180);
    }

    @Test
    void entityResolutionAndPendingTurnDefaultOnAndCanBeDisabled() {
        // 默认开启（null 归一为 true）
        assertThat(AgentProperties.defaults().dialogue().isEntityResolutionEnabled()).isTrue();
        assertThat(AgentProperties.defaults().dialogue().isPendingTurnEnabled()).isTrue();
        // 显式关闭后行为回落
        AgentProperties.Dialogue off = new AgentProperties.Dialogue(10, 180, false, false);
        assertThat(off.isEntityResolutionEnabled()).isFalse();
        assertThat(off.isPendingTurnEnabled()).isFalse();
    }
}

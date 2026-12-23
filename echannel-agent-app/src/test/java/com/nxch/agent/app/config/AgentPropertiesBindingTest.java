package com.nxch.agent.app.config;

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

        assertThat(properties.getModel().getProvider()).isEqualTo("newland");
        assertThat(properties.getModel().getMaxTokens()).isEqualTo(4096);
        assertThat(properties.getModel().getNewland().getRetryMaxTokens()).isEqualTo(8192);
        assertThat(properties.getDialogue().getTimeoutSeconds()).isEqualTo(180);
    }

    @Test
    void defaultsKeepOtherProvidersUnchanged() {
        AgentProperties properties = new AgentProperties();

        assertThat(properties.getModel().getMaxTokens()).isEqualTo(1024);
        assertThat(properties.getModel().getNewland().getRetryMaxTokens()).isEqualTo(8192);
        assertThat(properties.getDialogue().getTimeoutSeconds()).isEqualTo(180);
    }

    @Test
    void dialogueTimeoutIsClampedToSafeRange() {
        AgentProperties properties = new AgentProperties();

        properties.getDialogue().setTimeoutSeconds(5);
        assertThat(properties.getDialogue().effectiveTimeoutSeconds()).isEqualTo(30);

        properties.getDialogue().setTimeoutSeconds(9999);
        assertThat(properties.getDialogue().effectiveTimeoutSeconds()).isEqualTo(600);

        properties.getDialogue().setTimeoutSeconds(180);
        assertThat(properties.getDialogue().effectiveTimeoutSeconds()).isEqualTo(180);
    }
}

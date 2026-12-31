package com.nxch.agent.runtime.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 插话配置默认值与绑定覆盖。 */
class AgentPropertiesTest {

    @Test
    void interjectionDefaultsOnWithQueueCapacityEight() {
        AgentProperties.Dialogue dialogue = AgentProperties.defaults().dialogue();
        assertThat(dialogue.isInterjectionEnabled()).isTrue();
        assertThat(dialogue.interjectionQueueCapacity()).isEqualTo(8);

        assertThat(new AgentProperties.Dialogue(10, 180, true, true).isInterjectionEnabled()).isTrue();
        assertThat(new AgentProperties.Dialogue(10, 180, true, true).interjectionQueueCapacity()).isEqualTo(8);
    }

    @Test
    void interjectionConfigBindsAndCanBeDisabled() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("custom", Map.of(
                "agent.dialogue.interjection-enabled", "false",
                "agent.dialogue.interjection-queue-capacity", "3")));
        AgentProperties properties = Binder.get(environment)
                .bind("agent", Bindable.of(AgentProperties.class)).get();
        AgentProperties.Dialogue dialogue = properties.dialogue();
        assertThat(dialogue.isInterjectionEnabled()).isFalse();
        assertThat(dialogue.interjectionQueueCapacity()).isEqualTo(3);
    }
}

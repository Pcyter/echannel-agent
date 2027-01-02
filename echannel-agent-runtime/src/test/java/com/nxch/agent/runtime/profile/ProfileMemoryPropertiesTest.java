package com.nxch.agent.runtime.profile;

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

class ProfileMemoryPropertiesTest {

    @Test
    void defaultsMatchContract() {
        ProfileMemoryProperties p = new ProfileMemoryProperties();
        assertThat(p.isEnabled()).isTrue();
        assertThat(p.getStore()).isEqualTo("memory");
        assertThat(p.getKeyPrefix()).isEqualTo("nxch:agent:user-profile:");
        assertThat(p.getTtlDays()).isEqualTo(365);
        assertThat(p.getMaxFacts()).isEqualTo(20);
        assertThat(p.getMaxValueChars()).isEqualTo(200);
        assertThat(p.getMaxInjectedChars()).isEqualTo(1200);
        assertThat(p.getMaxTechStackItems()).isEqualTo(10);
        assertThat(p.isAutoCapture()).isFalse();
        assertThat(p.getMaxSerializedBytes()).isEqualTo(16 * 1024);
    }

    @Test
    void runtimeApplicationYmlBindsExpectedValues() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"));
        sources.forEach(source -> environment.getPropertySources().addFirst(source));
        ProfileMemoryProperties p = Binder.get(environment)
                .bind("agent.profile-memory", Bindable.of(ProfileMemoryProperties.class))
                .get();
        assertThat(p.isEnabled()).isTrue();
        assertThat(p.getStore()).isEqualTo("memory");
        assertThat(p.getKeyPrefix()).isEqualTo("nxch:agent:user-profile:");
        assertThat(p.getTtlDays()).isEqualTo(365);
        assertThat(p.getMaxFacts()).isEqualTo(20);
        assertThat(p.getMaxValueChars()).isEqualTo(200);
        assertThat(p.getMaxInjectedChars()).isEqualTo(1200);
        assertThat(p.getMaxTechStackItems()).isEqualTo(10);
        assertThat(p.isAutoCapture()).isFalse();
    }

    @Test
    void prodProfileOverridesStoreToRedis() throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                .load("application-prod", new ClassPathResource("application-prod.yml"));
        sources.forEach(source -> environment.getPropertySources().addFirst(source));
        ProfileMemoryProperties p = Binder.get(environment)
                .bind("agent.profile-memory", Bindable.of(ProfileMemoryProperties.class))
                .get();
        assertThat(p.getStore()).isEqualTo("redis");
        assertThat(p.isRedisStore()).isTrue();
        assertThat(p.getTtlDays()).isEqualTo(365);
    }
}

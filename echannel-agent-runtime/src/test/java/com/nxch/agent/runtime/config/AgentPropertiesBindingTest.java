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
        assertThat(properties.model().newland().retryMaxTokens()).isEqualTo(16384);
        assertThat(properties.dialogue().timeoutSeconds()).isEqualTo(180);
        assertThat(properties.model().dashscope().model()).isEqualTo("qwen-plus");
        assertThat(properties.session().store()).isEqualTo("memory");
        assertThat(properties.decomposition().isEnabled()).isTrue();
        assertThat(properties.decomposition().maxItems()).isEqualTo(10);
        assertThat(properties.decomposition().timeoutSeconds()).isEqualTo(120);
        assertThat(properties.decomposition().effectiveMaxTokens(4096)).isEqualTo(12288);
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
        assertThat(properties.decomposition().isEnabled()).isFalse();
        assertThat(properties.decomposition().maxItems()).isEqualTo(10);
        assertThat(properties.decomposition().timeoutSeconds()).isEqualTo(20);
        assertThat(properties.decomposition().effectiveMaxTokens(1024)).isEqualTo(4096);
        assertThat(properties.decomposition().effectiveMaxTokens(8192)).isEqualTo(8192);
        assertThat(properties.model().routing().enabled()).isFalse();
        assertThat(properties.model().routing().configFile()).isEqualTo("./data/model-config/model-config.json");
        assertThat(properties.model().routing().vision()).isEmpty();
        assertThat(properties.model().provider()).isEqualTo("mock");
    }

    @Test
    void routingConfigBindsFromEnvironment() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("custom",
                java.util.Map.of(
                        "agent.model.routing.enabled", "true",
                        "agent.model.routing.vision", "zhipu-vision",
                        "agent.model.routing.reasoning", "newland",
                        "agent.model.routing.lightweight", "zhipu",
                        "agent.model.routing.fallback", "zhipu",
                        "agent.model.routing.config-file", "/app/data/model-config.json")));
        AgentProperties custom = Binder.get(environment)
                .bind("agent", Bindable.of(AgentProperties.class)).get();
        assertThat(custom.model().routing().enabled()).isTrue();
        assertThat(custom.model().routing().vision()).isEqualTo("zhipu-vision");
        assertThat(custom.model().routing().reasoning()).isEqualTo("newland");
        assertThat(custom.model().routing().lightweight()).isEqualTo("zhipu");
        assertThat(custom.model().routing().fallback()).isEqualTo("zhipu");
        assertThat(custom.model().routing().configFile()).isEqualTo("/app/data/model-config.json");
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

    @Test
    void decompositionConfigBindsAndClampsToSafeRange() throws IOException {
        AgentProperties properties = bind("application.yml");
        assertThat(properties.decomposition().isEnabled()).isFalse();
        assertThat(properties.decomposition().maxItems()).isEqualTo(10);

        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(
                new org.springframework.core.env.MapPropertySource("custom", java.util.Map.of(
                        "agent.decomposition.enabled", "true",
                        "agent.decomposition.max-items", "3",
                        "agent.decomposition.timeout-seconds", "8",
                        "agent.decomposition.max-tokens", "6000")));
        AgentProperties custom = Binder.get(environment)
                .bind("agent", Bindable.of(AgentProperties.class)).get();
        assertThat(custom.decomposition().isEnabled()).isTrue();
        assertThat(custom.decomposition().maxItems()).isEqualTo(3);
        assertThat(custom.decomposition().timeoutSeconds()).isEqualTo(8);
        assertThat(custom.decomposition().effectiveMaxTokens(1024)).isEqualTo(6000);

        assertThat(new AgentProperties.Decomposition(true, 999, 999, 0).maxItems()).isEqualTo(20);
        assertThat(new AgentProperties.Decomposition(true, 0, 1, 0).timeoutSeconds()).isEqualTo(5);
    }

    @Test
    void userSkillsConfigDefaultsAndCanBeDisabled() throws IOException {
        AgentProperties defaults = AgentProperties.defaults();
        AgentProperties.UserSkills us = defaults.userSkills();
        assertThat(us.isEnabled()).isTrue();
        assertThat(us.isGlobalEnabled()).isTrue();
        assertThat(us.root()).isEqualTo("./data/user-skills");
        assertThat(us.globalRoot()).isEqualTo("./data/skills-global");
        assertThat(us.maxSkillContentChars()).isEqualTo(100_000);
        assertThat(us.maxFileBytes()).isEqualTo(1_048_576);
        assertThat(us.maxArchiveBytes()).isEqualTo(10_485_760);
        assertThat(us.maxArchiveUncompressedBytes()).isEqualTo(52_428_800);
        assertThat(us.maxEntriesPerArchive()).isEqualTo(200);
        assertThat(us.maxSkillsPerUser()).isEqualTo(50);
        assertThat(us.maxSkillsGlobal()).isEqualTo(100);
        assertThat(us.trashRetentionDays()).isEqualTo(7);
        assertThat(us.blockedExtensions()).containsExactly(".exe", ".dll", ".so", ".class", ".jar", ".bat", ".cmd", ".ps1");

        AgentProperties fromYaml = bind("application.yml");
        assertThat(fromYaml.userSkills().isEnabled()).isTrue();
        assertThat(fromYaml.userSkills().root()).isEqualTo("./data/user-skills");

        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("custom",
                java.util.Map.of(
                        "agent.user-skills.enabled", "false",
                        "agent.user-skills.global-enabled", "false",
                        "agent.user-skills.root", "D:/custom/user-skills",
                        "agent.user-skills.max-skills-per-user", "3")));
        AgentProperties custom = Binder.get(environment)
                .bind("agent", Bindable.of(AgentProperties.class)).get();
        assertThat(custom.userSkills().isEnabled()).isFalse();
        assertThat(custom.userSkills().isGlobalEnabled()).isFalse();
        assertThat(custom.userSkills().root()).isEqualTo("D:/custom/user-skills");
        assertThat(custom.userSkills().maxSkillsPerUser()).isEqualTo(3);
    }

    @Test
    void harnessConfigBindsDefaultsAndCanRollBackToLegacy() throws IOException {
        AgentProperties defaults = AgentProperties.defaults();
        assertThat(defaults.harness().isHarnessMode()).isTrue();
        assertThat(defaults.harness().workspace()).isEqualTo("./.agentscope/workspace");
        assertThat(defaults.harness().isPlanModeEnabled()).isTrue();
        assertThat(defaults.harness().isTaskListEnabled()).isTrue();
        assertThat(defaults.harness().compactionTriggerMessages()).isEqualTo(20);
        assertThat(defaults.harness().compactionKeepMessages()).isEqualTo(10);
        assertThat(defaults.harness().toolResultEvictionChars()).isEqualTo(80_000);
        assertThat(defaults.harness().sandboxImage()).isEqualTo("ubuntu:24.04");
        assertThat(defaults.harness().sandboxIsolationScope()).isEqualTo("SESSION");
        assertThat(defaults.harness().sandboxTimeoutSeconds()).isEqualTo(300);
        assertThat(defaults.harness().stateKeyPrefix()).isEqualTo("nxch:agent:state:");

        AgentProperties fromYaml = bind("application.yml");
        assertThat(fromYaml.harness().isHarnessMode()).isTrue();
        assertThat(fromYaml.harness().planModeEnabled()).isTrue();
        assertThat(fromYaml.harness().compactionTriggerMessages()).isEqualTo(20);
        assertThat(fromYaml.harness().sandboxIsolationScope()).isEqualTo("SESSION");
        assertThat(fromYaml.harness().snapshotKeyPrefix()).isEqualTo("nxch:agent:snapshot:");

        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource("custom",
                java.util.Map.of(
                        "agent.harness.mode", "legacy",
                        "agent.harness.plan-mode-enabled", "false",
                        "agent.harness.compaction-trigger-messages", "30",
                        "agent.harness.compaction-keep-messages", "5")));
        AgentProperties custom = Binder.get(environment)
                .bind("agent", Bindable.of(AgentProperties.class)).get();
        assertThat(custom.harness().isHarnessMode()).isFalse();
        assertThat(custom.harness().isPlanModeEnabled()).isFalse();
        assertThat(custom.harness().compactionTriggerMessages()).isEqualTo(30);
        assertThat(custom.harness().compactionKeepMessages()).isEqualTo(5);
    }
}

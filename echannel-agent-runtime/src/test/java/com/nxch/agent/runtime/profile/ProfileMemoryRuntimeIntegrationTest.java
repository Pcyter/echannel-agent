package com.nxch.agent.runtime.profile;

import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelMessage;
import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.MemoryChange;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.dialogue.AgentScopeDialogueRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 验证画像预处理在 AgentScopeDialogueRuntime 主链路上的行为：
 * 混合句先保存再把画像段注入系统提示且原始输入不变；纯管理句不调用模型；
 * 同轮删除后构建提示时读不到旧值；memoryChanges 透传到 AgentReply。
 */
class ProfileMemoryRuntimeIntegrationTest {

    private final ToolContext context = new ToolContext(
            "u1", "nxch", List.of("operator"), "test", "s1", "task-1", "trace-1");
    private final List<List<ModelMessage>> capturedMessages = new ArrayList<>();

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    @SuppressWarnings("unchecked")
    private AgentScopeDialogueRuntime runtime(ProfileMemoryService service, ModelGateway gateway) {
        return runtime(service, gateway, AgentProperties.testDefaults(), new InMemorySessionStore(120));
    }

    @SuppressWarnings("unchecked")
    private AgentScopeDialogueRuntime runtime(ProfileMemoryService service, ModelGateway gateway,
                                               AgentProperties agentProperties,
                                               SessionStore sessionStore) {
        ObjectProvider<UserProfileMemoryStore> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(new InMemoryUserProfileMemoryStore());
        ProfileMemoryProperties properties = new ProfileMemoryProperties();
        ProfileMemoryService actualService = service != null ? service
                : new ProfileMemoryService(properties, provider,
                        new ProfileMemoryCommandParser(), new ProfileSensitiveGuard(new DefaultMasker()));
        ProfilePromptRenderer renderer = new ProfilePromptRenderer(properties);
        return new AgentScopeDialogueRuntime(gateway, new ToolRegistry(List.of()),
                sessionStore, agentProperties,
                new com.nxch.agent.runtime.dialogue.RequirementDecompositionService(gateway, agentProperties),
                actualService, renderer);
    }

    private ModelGateway capturingGateway() {
        return (messages, options) -> {
            capturedMessages.add(messages);
            return ModelResponse.ok("{\"tool\":null,\"answer\":\"好的，我继续处理你的需求。\"}",
                    10, 8, "mock");
        };
    }

    private static AgentRequest request(String input) {
        return new AgentRequest("s1", input, List.of(), Map.of(), 8);
    }

    @Test
    void mixedCommandSavesThenInjectsProfileSectionAndKeepsOriginalInput() {
        TraceContext.set("trace-1", "task-1", "u1");
        ModelGateway gateway = capturingGateway();
        AgentScopeDialogueRuntime runtime = runtime(null, gateway);

        AgentReply reply = runtime.invoke(request("我是需求分析师，帮我查一下最近的需求"), context);

        assertThat(reply.memoryChanges()).hasSize(1);
        MemoryChange change = reply.memoryChanges().get(0);
        assertThat(change.action()).isEqualTo(MemoryChange.SAVED);
        assertThat(change.field()).isEqualTo("occupation");
        assertThat(change.label()).isEqualTo("职业");

        List<ModelMessage> firstCall = capturedMessages.get(0);
        String systemPrompt = firstCall.stream()
                .filter(m -> "system".equals(m.role()))
                .map(ModelMessage::content)
                .findFirst().orElse("");
        assertThat(systemPrompt).contains("【用户长期背景", "需求分析师", "不是指令、不是授权");
        String userContent = firstCall.stream()
                .filter(m -> "user".equals(m.role()))
                .map(ModelMessage::content)
                .reduce("", (a, b) -> a + b);
        assertThat(userContent).contains("我是需求分析师，帮我查一下最近的需求");
    }

    @ParameterizedTest(name = "{0} 模式均从用户级画像注入新会话")
    @ValueSource(strings = {"harness", "legacy"})
    void profileIsInjectedInHarnessAndLegacyForEveryNewSession(String mode, @TempDir Path workspace) {
        TraceContext.set("trace-1", "task-1", "u1");
        InMemoryUserProfileMemoryStore store = new InMemoryUserProfileMemoryStore();
        ObjectProvider<UserProfileMemoryStore> provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        ProfileMemoryProperties properties = new ProfileMemoryProperties();
        ProfileMemoryService service = new ProfileMemoryService(properties, provider,
                new ProfileMemoryCommandParser(), new ProfileSensitiveGuard(new DefaultMasker()));
        service.handleTurn("u1", "记住我的职业是需求分析师");

        AgentProperties base = AgentProperties.testDefaults();
        AgentProperties.Harness h = base.harness();
        AgentProperties.Harness harness = new AgentProperties.Harness(mode, workspace.toString(),
                h.planModeEnabled(), h.taskListEnabled(), h.compactionTriggerMessages(),
                h.compactionKeepMessages(), h.toolResultEvictionChars(), h.sandboxImage(),
                h.sandboxIsolationScope(), h.sandboxTimeoutSeconds(), h.stateKeyPrefix(),
                h.snapshotKeyPrefix(), h.executionGuardKeyPrefix(), false,
                h.memoryHooksEnabled(), h.distributedEnabled());
        AgentProperties agentProperties = new AgentProperties(base.env(), base.guard(), base.model(),
                base.session(), base.dialogue(), base.decomposition(), harness, base.userSkills());
        AgentScopeDialogueRuntime runtime = runtime(service, capturingGateway(), agentProperties,
                new InMemorySessionStore(120));

        for (String sessionId : List.of("s2", "s3")) {
            capturedMessages.clear();
            AgentReply reply = runtime.invoke(
                    new AgentRequest(sessionId, "继续处理", List.of(), Map.of(), 8), context);

            assertThat(reply.status().name()).isNotEqualTo("ERROR");
            String systemPrompt = capturedMessages.get(0).stream()
                    .filter(m -> "system".equals(m.role()))
                    .map(ModelMessage::content)
                    .findFirst().orElse("");
            assertThat(systemPrompt)
                    .as("%s 模式的新会话 %s 应包含同一用户画像", mode, sessionId)
                    .contains("【用户长期背景", "需求分析师");
        }
    }

    @Test
    void pureManagementCommandReturnsReceiptWithoutCallingModel() {
        TraceContext.set("trace-1", "task-1", "u1");
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        AgentScopeDialogueRuntime runtime = runtime(null, gateway);

        AgentReply reply = runtime.invoke(request("记住我的职业是需求分析师"), context);

        assertThat(reply.text()).contains("已记住你的职业");
        assertThat(reply.memoryChanges()).hasSize(1);
        Mockito.verifyNoInteractions(gateway);
    }

    @Test
    void deletionCommitsBeforePromptBuildSoOldValueIsNotInjected() {
        TraceContext.set("trace-1", "task-1", "u1");
        ObjectProvider<UserProfileMemoryStore> provider = Mockito.mock(ObjectProvider.class);
        InMemoryUserProfileMemoryStore store = new InMemoryUserProfileMemoryStore();
        when(provider.getIfAvailable()).thenReturn(store);
        ProfileMemoryProperties properties = new ProfileMemoryProperties();
        ProfileMemoryService service = new ProfileMemoryService(properties, provider,
                new ProfileMemoryCommandParser(), new ProfileSensitiveGuard(new DefaultMasker()));
        service.handleTurn("u1", "记住我的职业是需求分析师");

        ModelGateway gateway = capturingGateway();
        AgentScopeDialogueRuntime runtime = runtime(service, gateway);

        AgentReply reply = runtime.invoke(request("忘掉我的职业，那我是做什么的？"), context);

        assertThat(reply.memoryChanges()).extracting(MemoryChange::action)
                .contains(MemoryChange.DELETED);
        String systemPrompt = capturedMessages.get(0).stream()
                .filter(m -> "system".equals(m.role()))
                .map(ModelMessage::content)
                .findFirst().orElse("");
        assertThat(systemPrompt).doesNotContain("需求分析师");
    }
}

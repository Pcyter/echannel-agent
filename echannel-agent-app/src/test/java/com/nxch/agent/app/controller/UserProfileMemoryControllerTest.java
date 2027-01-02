package com.nxch.agent.app.controller;

import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.runtime.profile.InMemoryUserProfileMemoryStore;
import com.nxch.agent.runtime.profile.ProfileMemoryCommandParser;
import com.nxch.agent.runtime.profile.ProfileMemoryProperties;
import com.nxch.agent.runtime.profile.ProfileMemoryService;
import com.nxch.agent.runtime.profile.ProfileSensitiveGuard;
import com.nxch.agent.runtime.profile.UserProfileMemoryStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * REST 契约：GET/DELETE 返回同一 Snapshot 结构；身份只取自 TraceContext；
 * 删除必须明确有效字段或 all=true；关闭与匿名不写入。
 */
class UserProfileMemoryControllerTest {

    private MockMvc mockMvc;
    private InMemoryUserProfileMemoryStore store;
    private ProfileMemoryProperties properties;
    private ObjectProvider<ProfileMemoryService> provider;
    private ProfileMemoryService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        properties = new ProfileMemoryProperties();
        store = new InMemoryUserProfileMemoryStore(properties);
        ObjectProvider<UserProfileMemoryStore> storeProvider = Mockito.mock(ObjectProvider.class);
        when(storeProvider.getIfAvailable()).thenReturn(store);
        service = new ProfileMemoryService(properties, storeProvider,
                new ProfileMemoryCommandParser(), new ProfileSensitiveGuard(new DefaultMasker()));
        provider = Mockito.mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(service);
        mockMvc = MockMvcBuilders.standaloneSetup(new UserProfileMemoryController(provider))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        TraceContext.set("trace-1", "task-1", "alice");
    }

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    @Test
    void getReturnsEmptySnapshotForNewUser() throws Exception {
        mockMvc.perform(get("/api/v1/profile/memory"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.anonymous").value(false))
                .andExpect(jsonPath("$.data.facts").isArray())
                .andExpect(jsonPath("$.data.facts").isEmpty());
    }

    @Test
    void getReturnsSavedFactsWithChineseLabels() throws Exception {
        service.handleTurn("alice", "记住我的职业是需求分析师");

        mockMvc.perform(get("/api/v1/profile/memory"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.facts[0].field").value("occupation"))
                .andExpect(jsonPath("$.data.facts[0].label").value("职业"))
                .andExpect(jsonPath("$.data.facts[0].value").value("需求分析师"))
                .andExpect(jsonPath("$.data.facts[0].updatedAt").isNotEmpty());
    }

    @Test
    void deleteFieldReturnsSameSnapshotShapeAndRemovesOnlyThatField() throws Exception {
        service.handleTurn("alice", "记住我的职业是需求分析师");
        service.handleTurn("alice", "我的团队是平台组");

        mockMvc.perform(delete("/api/v1/profile/memory/occupation"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.anonymous").value(false))
                .andExpect(jsonPath("$.data.facts").isArray())
                .andExpect(jsonPath("$.data.facts[0].field").value("team"))
                .andExpect(jsonPath("$.data.facts[0].label").value("团队"));
    }

    @Test
    void deleteAllRequiresExplicitAllFlagAndThenClears() throws Exception {
        service.handleTurn("alice", "记住我的职业是需求分析师");

        mockMvc.perform(delete("/api/v1/profile/memory"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        assertThatStoreStillHasOccupation();

        mockMvc.perform(delete("/api/v1/profile/memory").param("all", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.facts").isEmpty())
                .andExpect(jsonPath("$.data.updatedAt").doesNotExist());
    }

    @Test
    void invalidFieldReturns400AndDoesNotDelete() throws Exception {
        service.handleTurn("alice", "记住我的职业是需求分析师");

        mockMvc.perform(delete("/api/v1/profile/memory/not_a_field"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        assertThatStoreStillHasOccupation();
    }

    @Test
    void anonymousGetsEmptySnapshotAndDeleteDoesNotWrite() throws Exception {
        TraceContext.clear();

        mockMvc.perform(get("/api/v1/profile/memory"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.anonymous").value(true))
                .andExpect(jsonPath("$.data.facts").isEmpty());

        mockMvc.perform(delete("/api/v1/profile/memory/occupation"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.anonymous").value(true))
                .andExpect(jsonPath("$.data.facts").isEmpty());
        assertThat(store.load("anonymous")).isEmpty();
    }

    @Test
    void disabledServiceReturnsEnabledFalseSnapshotWithoutWrites() throws Exception {
        properties.setEnabled(false);

        mockMvc.perform(get("/api/v1/profile/memory"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.facts").isEmpty());

        mockMvc.perform(delete("/api/v1/profile/memory/occupation"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
        assertThat(store.load("alice")).isEmpty();
    }

    @Test
    void ignoresClientSuppliedUserIdAndUsesTraceIdentity() throws Exception {
        service.handleTurn("alice", "记住我的职业是需求分析师");

        mockMvc.perform(get("/api/v1/profile/memory").param("userId", "bob"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.facts[0].value").value("需求分析师"));
        mockMvc.perform(delete("/api/v1/profile/memory/occupation").param("userId", "bob"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.facts").isEmpty());
    }

    @Test
    void missingServiceBeanReturnsDisabledSnapshot() throws Exception {
        when(provider.getIfAvailable()).thenReturn(null);

        mockMvc.perform(get("/api/v1/profile/memory"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
        mockMvc.perform(delete("/api/v1/profile/memory/occupation"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
    }

    private void assertThatStoreStillHasOccupation() {
        org.assertj.core.api.Assertions.assertThat(store.load("alice").orElseThrow().facts())
                .containsKey("occupation");
    }
}

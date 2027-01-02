package com.nxch.agent.app.controller;

import com.nxch.agent.app.service.GlobalSkillAdminService;
import com.nxch.agent.app.service.ModelConfigAdminService;
import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.core.guard.DefaultDataClassifier;
import com.nxch.agent.core.guard.DefaultGatekeeper;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.model.ModelConfigStore;
import com.nxch.agent.core.model.ModelRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Path;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 模型接入管理接口契约：掩码回显、参数校验、连通性测试与热更新。 */
class ModelConfigAdminControllerTest {

    @TempDir
    Path tempDir;

    private MockMvc mvc;

    @BeforeEach
    void setup() {
        ModelRegistry registry = new ModelRegistry(
                new ModelConfigStore(tempDir.resolve("model-config.json").toString()),
                new DefaultGatekeeper(new DefaultDataClassifier("L1"), new DefaultMasker(), 32768),
                event -> { }, ModelRegistry.RoutingDefaults.of());
        registry.reload();
        ObjectProvider<ModelRegistry> provider = new ObjectProvider<>() {
            @Override
            public ModelRegistry getObject() {
                return registry;
            }

            @Override
            public ModelRegistry getIfAvailable() {
                return registry;
            }

            @Override
            public ModelRegistry getIfUnique() {
                return registry;
            }

            @Override
            public ModelRegistry getObject(Object... args) {
                return registry;
            }
        };
        ModelConfigAdminService service = new ModelConfigAdminService(provider,
                new GlobalSkillAdminService(null, null, null, null));
        mvc = MockMvcBuilders.standaloneSetup(new ModelConfigAdminController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        AuthContext.set(new AuthContext.Principal(1L, 1L, "admin", "ADMIN", false, false));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
    }

    @Test
    void listMasksCredentialsAndNeverReturnsPlainSecret() throws Exception {
        mvc.perform(get("/api/v1/admin/models"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.entries[?(@.id=='zhipu-flash')].credentialStatus").value("未配置"))
                .andExpect(jsonPath("$.data.routing.applied").value(true));
    }

    @Test
    void createKimiModelTakesEffectAndMasksCredential() throws Exception {
        String body = """
                {
                  "id": "kimi",
                  "name": "Kimi",
                  "protocol": "OPENAI_COMPATIBLE",
                  "baseUrl": "https://api.moonshot.cn/v1",
                  "model": "kimi-k2",
                  "credential": "sk-kimi-very-secret",
                  "authStyle": "BEARER",
                  "supportsMultimodal": false,
                  "connectTimeoutMs": 3000,
                  "readTimeoutMs": 60000,
                  "roles": ["LIGHTWEIGHT"],
                  "enabled": true
                }
                """;
        mvc.perform(post("/api/v1/admin/models").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.entries[?(@.id=='kimi')].name").value("Kimi"))
                .andExpect(jsonPath("$.data.entries[?(@.id=='kimi')].credentialStatus")
                        .value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("已配置"))));
    }

    @Test
    void invalidProtocolIsRejectedWithReadableError() throws Exception {
        String body = """
                {"id":"bad","name":"Bad","protocol":"UNKNOWN","baseUrl":"https://x","model":"m"}
                """;
        mvc.perform(post("/api/v1/admin/models").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void probeUnavailableEndpointReportsFailureTruthfully() throws Exception {
        mvc.perform(post("/api/v1/admin/models/zhipu-flash/probe"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reachable").value(false))
                .andExpect(jsonPath("$.data.message").exists());
    }

    @Test
    void routingUpdateChangesRoles() throws Exception {
        String body = """
                {"vision":"zhipu-vision","reasoning":"newland","lightweight":"zhipu-flash","fallback":"zhipu-flash"}
                """;
        mvc.perform(put("/api/v1/admin/models/routing").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.routing.reasoning").value("newland"));
    }

    @Test
    void routingToUnknownOrDisabledChannelIsRejected() throws Exception {
        String body = """
                {"vision":"zhipu-vision","reasoning":"no-such-channel","lightweight":"zhipu-flash","fallback":""}
                """;
        mvc.perform(put("/api/v1/admin/models/routing").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }
}

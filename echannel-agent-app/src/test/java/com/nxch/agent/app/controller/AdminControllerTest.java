package com.nxch.agent.app.controller;

import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端只读契约测试（standalone MockMvc，Boot 4 无 @AutoConfigureMockMvc）。
 *
 * <p>覆盖范围是控制台与运维脚本依赖的字段结构：健康摘要与工具清单。
 * 这层契约在共享 Web 基建（ApiResponse / TraceIdFilter / 异常骨架）迁移时必须保持不变。</p>
 */
class AdminControllerTest {

    private MockMvc mvc;
    private AgentProperties properties;

    @BeforeEach
    void setup() {
        properties = AgentProperties.testDefaults();

        SessionStore sessionStore = mock(SessionStore.class);
        when(sessionStore.type()).thenReturn("memory");
        when(sessionStore.load(anyString())).thenReturn(Optional.<SessionData>empty());

        AdminController controller = new AdminController(
                new ToolRegistry(List.of(fakeTool())), sessionStore, properties);

        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static AgentTool<String, String> fakeTool() {
        return new AgentTool<>() {
            @Override
            public String name() {
                return "config_snapshot";
            }

            @Override
            public String description() {
                return "读取配置快照；不要在排查业务数据时使用。";
            }

            @Override
            public Class<String> inputType() {
                return String.class;
            }

            @Override
            public Permission permission() {
                return Permission.READ_ONLY;
            }

            @Override
            public String invoke(String input, ToolContext ctx) {
                return input;
            }
        };
    }

    @Test
    void 健康摘要字段结构与控制台一致() throws Exception {
        mvc.perform(get("/api/v1/admin/health/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.message").value("ok"))
                .andExpect(jsonPath("$.traceId").exists())
                .andExpect(jsonPath("$.data.env").value("local"))
                .andExpect(jsonPath("$.data.modelProvider").value("mock"))
                .andExpect(jsonPath("$.data.sessionStore").value("memory"))
                .andExpect(jsonPath("$.data.toolCount").value(1))
                .andExpect(jsonPath("$.data.pendingApprovals").doesNotExist())
                .andExpect(jsonPath("$.data.guardDefaultClass").value("L1"));
    }

    @Test
    void 工具清单暴露权限超时与体积上限() throws Exception {
        mvc.perform(get("/api/v1/admin/tools"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("config_snapshot"))
                .andExpect(jsonPath("$.data[0].permission").value("READ_ONLY"))
                .andExpect(jsonPath("$.data[0].timeoutSeconds").value(10))
                .andExpect(jsonPath("$.data[0].maxResultBytes").value(8192))
                .andExpect(jsonPath("$.data[0].description").exists());
    }

    /** 未匹配路由必须 404 且 code=404，不能落到兜底 500。 */
    @Test
    void 未匹配路由映射404且不泄露内部信息() {
        var resp = new GlobalExceptionHandler().handleNotFound(
                new NoResourceFoundException(HttpMethod.GET, "/api/v1/not-exists", null));

        assertThat(resp.getStatusCode().value()).isEqualTo(404);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().code()).isEqualTo(404);
        assertThat(resp.getBody().message()).isEqualTo("接口不存在或已下线。");
    }
}

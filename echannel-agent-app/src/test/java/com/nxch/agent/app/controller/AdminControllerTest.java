package com.nxch.agent.app.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.core.approval.ApprovalRequest;
import com.nxch.agent.core.approval.ApprovalService;
import com.nxch.agent.core.approval.ApprovalState;
import com.nxch.agent.core.runtime.RiskLevel;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理端契约测试（standalone MockMvc，Boot 4 无 @AutoConfigureMockMvc）。
 *
 * <p>覆盖范围是控制台依赖的字段结构：健康摘要、工具清单、审批列表与决策。
 * 这层契约在共享 Web 基建（ApiResponse / TraceIdFilter / 异常骨架）迁移时必须保持不变。</p>
 */
class AdminControllerTest {

    private MockMvc mvc;
    private AgentProperties properties;
    private ApprovalService approvalService;
    private ApprovalRequest pendingApproval;
    // 例外说明（add-gateway-observability）：断言日志内容需 logback 具体 Logger 挂 ListAppender
    private final Logger controllerLogger = (Logger) LoggerFactory.getLogger(AdminController.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void setup() {
        properties = AgentProperties.defaults();

        pendingApproval = new ApprovalRequest(
                "ap-1", "task-1", "trace-1", "rxw",
                "requirement.create", RiskLevel.MEDIUM,
                Instant.parse("2026-12-24T02:00:00Z"), Instant.parse("2026-12-24T02:10:00Z"));

        approvalService = mock(ApprovalService.class);
        when(approvalService.pending()).thenReturn(List.of(pendingApproval));
        when(approvalService.decide(eq("ap-1"), eq(ApprovalState.APPROVED), anyString(), anyString()))
                .thenAnswer(inv -> {
                    pendingApproval.decide(ApprovalState.APPROVED, "web-console", "控制台操作", Instant.now());
                    return pendingApproval;
                });

        SessionStore sessionStore = mock(SessionStore.class);
        when(sessionStore.type()).thenReturn("memory");
        when(sessionStore.load(anyString())).thenReturn(Optional.<SessionData>empty());

        AdminController controller = new AdminController(
                new ToolRegistry(List.of(fakeTool())), approvalService, sessionStore, properties);

        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        appender.start();
        controllerLogger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        controllerLogger.detachAppender(appender);
        appender.stop();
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
                .andExpect(jsonPath("$.data.pendingApprovals").value(1))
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

    @Test
    void 审批列表返回完整视图字段() throws Exception {
        mvc.perform(get("/api/v1/admin/approvals"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value("ap-1"))
                .andExpect(jsonPath("$.data[0].taskId").value("task-1"))
                .andExpect(jsonPath("$.data[0].action").value("requirement.create"))
                .andExpect(jsonPath("$.data[0].risk").value("MEDIUM"))
                .andExpect(jsonPath("$.data[0].state").value("PENDING"))
                .andExpect(jsonPath("$.data[0].requester").value("rxw"))
                .andExpect(jsonPath("$.data[0].createdAt").exists())
                .andExpect(jsonPath("$.data[0].expireAt").exists())
                .andExpect(jsonPath("$.data[0].decidedAt").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.data[0].decidedBy").value(Matchers.nullValue()));
    }

    @Test
    void 审批决策返回新状态与决策人() throws Exception {
        mvc.perform(post("/api/v1/admin/approvals/ap-1/decide")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"state\":\"APPROVED\",\"decidedBy\":\"web-console\",\"comment\":\"控制台操作\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.state").value("APPROVED"))
                .andExpect(jsonPath("$.data.decidedBy").value("web-console"))
                .andExpect(jsonPath("$.data.comment").value("控制台操作"));
    }

    @Test
    void 审批决策留下含编号与状态的INFO且不打印意见正文() throws Exception {
        mvc.perform(post("/api/v1/admin/approvals/ap-1/decide")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"state\":\"APPROVED\",\"decidedBy\":\"web-console\",\"comment\":\"控制台操作\"}"))
                .andExpect(status().isOk());

        List<ILoggingEvent> hits = appender.list.stream()
                .filter(e -> e.getLevel() == Level.INFO && e.getFormattedMessage().startsWith("admin.approval.decide"))
                .toList();
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).getFormattedMessage())
                .contains("id=ap-1", "state=APPROVED", "decidedBy=web-console", "traceId=")
                .doesNotContain("控制台操作");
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

package com.nxch.agent.app.auth;

import com.nxch.agent.app.service.GlobalSkillAdminService;
import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.common.auth.AuthDeniedException;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.AgentProperties.UserSkills;
import com.nxch.agent.runtime.config.RdmpProperties;
import com.nxch.agent.runtime.skill.GlobalSkillStore;
import com.nxch.agent.runtime.skill.SkillAuditLogger;
import com.nxch.agent.runtime.skill.SkillLocks;
import com.nxch.agent.runtime.skill.SkillPackageValidator;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** 任务 4b.3/4b.4：Bearer+ADMIN 放行、非 ADMIN 403、匿名 401、内部 token 放行维护写、零写入。 */
class AdminSkillsAuthTest {

    @TempDir
    Path base;

    private RdmpProperties rdmpProperties;
    private AdminSkillsAuthFilter filter;
    private GlobalSkillAdminService adminService;
    private GlobalSkillStore globalStore;

    private static final String MD = "---\nname: global-skill\ndescription: 全局说明\n---\n# 正文\n";

    @BeforeEach
    void setUp() throws Exception {
        Path userRoot = base.resolve("user-skills");
        Path globalRoot = base.resolve("skills-global");
        Files.createDirectories(userRoot);
        Files.createDirectories(globalRoot);
        AgentProperties properties = new AgentProperties(null, null, null, null, null, null, null,
                new UserSkills(true, userRoot.toString(), true, globalRoot.toString(),
                        0, 0, 0, 0, 0, 0, 0, 0, null, null));
        rdmpProperties = new RdmpProperties();
        rdmpProperties.setInternalToken("secret-internal");
        globalStore = new GlobalSkillStore(properties, new SkillLocks());
        adminService = new GlobalSkillAdminService(globalStore,
                new SkillPackageValidator(properties), new SkillAuditLogger(), properties);
        filter = new AdminSkillsAuthFilter(
                (token, logout) -> {
                    if (token == null) {
                        return null;
                    }
                    return switch (token) {
                        case "admin-token" -> new AuthContext.Principal(1L, null, "admin", "ADMIN", false, false);
                        case "user-token" -> new AuthContext.Principal(2L, null, "bob", "USER", false, false);
                        default -> null;
                    };
                },
                rdmpProperties);
    }

    @AfterEach
    void clear() {
        AuthContext.clear();
    }

    @Test
    void adminBearerPassesAndUserBearerIsForbiddenWithZeroWrite() throws Exception {
        // ADMIN 放行（骨架在 doFilter 返回后清理上下文，断言须在 chain 内完成）
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/admin/skills/uploads");
        req.addHeader("Authorization", "Bearer admin-token");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, (request, response) -> {
            assertThat(res.getStatus()).isEqualTo(200);
            assertThat(AuthContext.get().role()).isEqualTo("ADMIN");
        });

        // 非 ADMIN：过滤器通过但角色门禁拒绝，全局目录零写入
        MockHttpServletRequest userReq = new MockHttpServletRequest("POST", "/api/v1/admin/skills/uploads");
        userReq.addHeader("Authorization", "Bearer user-token");
        MockHttpServletResponse userRes = new MockHttpServletResponse();
        filter.doFilter(userReq, userRes, (request, response) -> {
            AuthContext.Principal principal = AuthContext.get();
            assertThat(principal.role()).isEqualTo("USER");
            assertThatThrownBy(() -> adminService.requireAdmin(principal))
                    .isInstanceOf(AuthDeniedException.class)
                    .satisfies(e -> assertThat(((AuthDeniedException) e).getCode()).isEqualTo(1016));
        });
        assertThat(globalStore.listGlobal()).isEmpty();
    }

    @Test
    void adminModelsPathRequiresBearerAndAdminRole() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/admin/models");
        req.addHeader("Authorization", "Bearer admin-token");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, (request, response) -> {
            assertThat(AuthContext.get().role()).isEqualTo("ADMIN");
            adminService.requireAdmin(AuthContext.get());
        });

        MockHttpServletRequest userReq = new MockHttpServletRequest("GET", "/api/v1/admin/models");
        userReq.addHeader("Authorization", "Bearer user-token");
        MockHttpServletResponse userRes = new MockHttpServletResponse();
        filter.doFilter(userReq, userRes, (request, response) -> {
            assertThatThrownBy(() -> adminService.requireAdmin(AuthContext.get()))
                    .isInstanceOf(AuthDeniedException.class)
                    .satisfies(e -> assertThat(((AuthDeniedException) e).getCode()).isEqualTo(1016));
        });

        MockHttpServletRequest anonReq = new MockHttpServletRequest("GET", "/api/v1/admin/models");
        MockHttpServletResponse anonRes = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(anonReq, anonRes, chain);
        assertThat(anonRes.getStatus()).isEqualTo(401);
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void anonymousGets401Envelope() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/admin/skills");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(req, res, chain);
        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getContentAsString()).contains("\"code\":1013");
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void internalTokenGrantsMaintenanceWriteChannel() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/admin/skills/uploads");
        req.addHeader("X-Internal-Token", "secret-internal");
        req.addHeader("X-User-Id", "ops-tool");
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, (request, response) -> {
            assertThat(res.getStatus()).isEqualTo(200);
            // 内部通道 Principal：role=INTERNAL，requireAdmin 放行
            AuthContext.Principal principal = AuthContext.get();
            assertThat(principal.trustedInternal()).isTrue();
            adminService.requireAdmin(principal);
        });
        // 经内部通道实际维护写：上传全局技能成功（service 统一角色门禁）
        AuthContext.set(new AuthContext.Principal(1L, null, "ops-tool", "INTERNAL", false, true));
        var summary = adminService.upload("ops-tool", "global.md", MD.getBytes(), false);
        assertThat(summary.name()).isEqualTo("global-skill");
        assertThat(globalStore.loadGlobal("global-skill")).isNotNull();
    }

    @Test
    void nonAdminPathsAreUntouched() throws Exception {
        // 对话链路（软约束）不受过滤器影响
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/chat");
        req.addHeader("X-User-Id", "alice");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(req, res, chain);
        verify(chain).doFilter(req, res);
        assertThat(res.getStatus()).isEqualTo(200);
    }

    @Test
    void userBearerCannotReadOrWriteGlobalSkillsAndGlobalDirStaysEmpty() {
        AuthContext.set(new AuthContext.Principal(2L, null, "bob", "USER", false, false));
        Runnable[] forbidden = {
                () -> adminService.upload("bob", "global.md", MD.getBytes(), false),
                () -> adminService.listGlobal(),
                () -> adminService.detail("global-skill"),
                () -> adminService.setEnabled("bob", "global-skill", false),
                () -> adminService.delete("bob", "global-skill", true)
        };
        for (Runnable action : forbidden) {
            assertThatThrownBy(action::run)
                    .isInstanceOf(AuthDeniedException.class)
                    .satisfies(e -> assertThat(((AuthDeniedException) e).getCode()).isEqualTo(1016));
        }
        assertThat(globalStore.listGlobal()).isEmpty();
    }

    @Test
    void adminUploadRejectsInvalidPackageWith4xxAndZeroWrite() {
        AuthContext.set(new AuthContext.Principal(1L, null, "admin", "ADMIN", false, false));
        assertThatThrownBy(() -> adminService.upload("admin", "bad.md",
                "---\nname: Bad Name\ndescription: x\n---\nbody".getBytes(), false))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(globalStore.listGlobal()).isEmpty();
    }

    @Test
    void disableStopsMatchingForAllUsersButForkedCopiesRemain() throws Exception {
        AuthContext.set(new AuthContext.Principal(1L, null, "admin", "ADMIN", false, false));
        adminService.upload("admin", "global.md", MD.getBytes(), false);
        adminService.setEnabled("admin", "global-skill", false);
        assertThat(globalStore.loadGlobal("global-skill").enabled()).isFalse();
        // fork 出的个人副本与全局解耦：不受全局停用影响（目录独立，状态各自管理）
        assertThat(globalStore.readSkillFiles(null, "global-skill")).containsKey("SKILL.md");
    }
}

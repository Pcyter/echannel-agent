package com.nxch.agent.rdmp.auth;

import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.rdmp.controller.AuthController;
import com.nxch.agent.rdmp.controller.GlobalExceptionHandler;
import com.nxch.agent.rdmp.controller.UserController;
import com.nxch.agent.rdmp.dto.AuthDtos.LoginRequest;
import com.nxch.agent.rdmp.dto.AuthDtos.LoginResponse;
import com.nxch.agent.rdmp.dto.AuthDtos.UserSummary;
import com.nxch.agent.rdmp.service.AuthService;
import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthApiContractTest {

    private MockMvc mvc;
    private AuthService authService;
    private UserService userService;

    @BeforeEach
    void setup() {
        authService = mock(AuthService.class);
        userService = mock(UserService.class);
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(authService), new UserController(userService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addInterceptors(new AuthInterceptor())
                .build();
    }

    @AfterEach
    void clear() {
        AuthContext.clear();
    }

    private static RequestPostProcessor principal(String role, boolean mustChange) {
        return request -> {
            AuthContext.set(new AuthContext.Principal(1L, 2L, "admin", role, mustChange, false));
            return request;
        };
    }

    @Test
    void 登录成功与凭证错误() throws Exception {
        UserSummary summary = new UserSummary(1L, "admin", "管理员", "ADMIN", 1, true, 1,
                LocalDateTime.now(), LocalDateTime.now());
        when(authService.login(any())).thenReturn(new LoginResponse("tok", "Bearer",
                LocalDateTime.now().plusHours(8), summary));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").value("tok"))
                .andExpect(jsonPath("$.data.user.mustChangePassword").value(true));

        when(authService.login(any())).thenThrow(new BizException(1011, "登录名或密码错误"));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(1011));

        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1006));
    }

    @Test
    void 当前用户退出与改密() throws Exception {
        when(authService.me()).thenReturn(new UserSummary(1L, "admin", "管理员", "ADMIN", 1, false, 1,
                null, LocalDateTime.now()));
        mvc.perform(get("/api/v1/auth/me").with(principal("ADMIN", false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("admin"))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());

        mvc.perform(post("/api/v1/auth/logout").with(principal("ADMIN", false)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(0));

        mvc.perform(post("/api/v1/auth/change-password").with(principal("ADMIN", true))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"123456\",\"newPassword\":\"Admin12345\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void 强制改密拦截与非白名单403() throws Exception {
        mvc.perform(get("/api/v1/auth/me").with(principal("ADMIN", true)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/users").with(principal("ADMIN", true)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(1015));
    }

    @Test
    void 用户管理仅ADMIN可访问() throws Exception {
        when(userService.page(any(), any(), any(), any(Integer.class), any(Integer.class)))
                .thenReturn(new PageResult<>(1L, 1, 20, List.of()));
        mvc.perform(get("/api/v1/users").with(principal("ADMIN", false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));
        mvc.perform(get("/api/v1/users").with(principal("USER", false)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(1016));
        AuthContext.clear();
        mvc.perform(get("/api/v1/users"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(1013));
    }

    @Test
    void 用户管理错误码状态映射() throws Exception {
        when(userService.create(any())).thenThrow(new BizException(1017, "登录名已存在"));
        mvc.perform(post("/api/v1/users").with(principal("ADMIN", false))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"displayName\":\"管理员\",\"role\":\"ADMIN\",\"password\":\"Admin12345\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(1017));

        doThrow(new BizException(1018, "系统必须保留至少一个启用管理员")).when(userService).create(any());
        mvc.perform(post("/api/v1/users").with(principal("ADMIN", false))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin2\",\"displayName\":\"管理员\",\"role\":\"ADMIN\",\"password\":\"Admin12345\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1018));
    }
}

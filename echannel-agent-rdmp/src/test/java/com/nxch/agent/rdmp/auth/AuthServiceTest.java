package com.nxch.agent.rdmp.auth;

import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.rdmp.config.AuthProperties;
import com.nxch.agent.rdmp.dto.AuthDtos.ChangePasswordRequest;
import com.nxch.agent.rdmp.dto.AuthDtos.LoginRequest;
import com.nxch.agent.rdmp.dto.AuthDtos.LoginResponse;
import com.nxch.agent.rdmp.entity.SysLoginSession;
import com.nxch.agent.rdmp.entity.SysUser;
import com.nxch.agent.rdmp.mapper.SysLoginSessionMapper;
import com.nxch.agent.rdmp.mapper.SysUserMapper;
import com.nxch.agent.rdmp.service.AuthService;
import com.nxch.agent.rdmp.service.BizException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    private SysUserMapper userMapper;
    private SysLoginSessionMapper sessionMapper;
    private PasswordEncoder encoder;
    private AuthProperties properties;
    private AuthService service;
    private SysUser user;

    @BeforeEach
    void setup() {
        userMapper = mock(SysUserMapper.class);
        sessionMapper = mock(SysLoginSessionMapper.class);
        encoder = new BCryptPasswordEncoder(4);
        properties = new AuthProperties();
        service = new AuthService(userMapper, sessionMapper, encoder, properties);
        user = new SysUser();
        user.setId(1L);
        user.setUsername("admin");
        user.setDisplayName("管理员");
        user.setRole("ADMIN");
        user.setStatus(1);
        user.setVersion(1);
        user.setMustChangePassword(1);
        user.setPasswordHash(encoder.encode("123456"));
        when(userMapper.selectOneByQuery(any())).thenReturn(user);
        when(userMapper.selectOneById(1L)).thenReturn(user);
    }

    @AfterEach
    void clear() {
        AuthContext.clear();
    }

    @Test
    void 登录成功签发随机令牌且仅存摘要() {
        LoginResponse response = service.login(new LoginRequest("admin", "123456"));
        assertThat(response.token()).isNotBlank().isNotEqualTo("123456");
        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresAt()).isAfter(LocalDateTime.now().plusHours(7));
        assertThat(response.user().username()).isEqualTo("admin");
        assertThat(response.user().mustChangePassword()).isTrue();

        ArgumentCaptor<SysLoginSession> captor = ArgumentCaptor.forClass(SysLoginSession.class);
        verify(sessionMapper).insert(captor.capture());
        SysLoginSession session = captor.getValue();
        assertThat(session.getTokenHash()).isEqualTo(AuthService.sha256(response.token()))
                .doesNotContain(response.token());
        verify(userMapper).update(user);
    }

    @Test
    void 账号不存在与密码错误同文案() {
        when(userMapper.selectOneByQuery(any())).thenReturn(null);
        assertThatThrownBy(() -> service.login(new LoginRequest("ghost", "123456")))
                .isInstanceOf(BizException.class)
                .extracting("code").isEqualTo(1011);
        assertThatThrownBy(() -> service.login(new LoginRequest("admin", "wrong")))
                .isInstanceOf(BizException.class)
                .extracting("code").isEqualTo(1011);
    }

    @Test
    void 停用账号登录被拒() {
        user.setStatus(0);
        assertThatThrownBy(() -> service.login(new LoginRequest("admin", "123456")))
                .isInstanceOf(BizException.class)
                .extracting("code").isEqualTo(1012);
    }

    @Test
    void 令牌校验覆盖有效过期撤销与停用() {
        SysLoginSession session = new SysLoginSession();
        session.setId(9L);
        session.setUserId(1L);
        session.setExpiresAt(LocalDateTime.now().plusHours(1));
        when(sessionMapper.selectOneByQuery(any())).thenReturn(session);

        String token = "test-token";
        AuthContext.Principal principal = service.authenticateBearer(token, false);
        assertThat(principal.username()).isEqualTo("admin");
        assertThat(principal.sessionId()).isEqualTo(9L);
        assertThat(principal.trustedInternal()).isFalse();

        session.setRevokedAt(LocalDateTime.now());
        assertThat(service.authenticateBearer(token, false)).isNull();
        assertThat(service.authenticateBearer(token, true).username()).isEqualTo("admin");

        session.setRevokedAt(null);
        session.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        assertThat(service.authenticateBearer(token, false)).isNull();

        session.setExpiresAt(LocalDateTime.now().plusHours(1));
        user.setStatus(0);
        assertThat(service.authenticateBearer(token, false)).isNull();
    }

    @Test
    void 改密撤销其他会话并清除强制改密() {
        AuthContext.set(new AuthContext.Principal(1L, 9L, "admin", "ADMIN", true, false));
        SysLoginSession keep = new SysLoginSession();
        keep.setId(9L);
        keep.setUserId(1L);
        SysLoginSession other = new SysLoginSession();
        other.setId(10L);
        other.setUserId(1L);
        when(sessionMapper.selectListByQuery(any())).thenReturn(List.of(other));

        service.changePassword(new ChangePasswordRequest("123456", "Admin12345"));
        assertThat(encoder.matches("Admin12345", user.getPasswordHash())).isTrue();
        assertThat(user.getMustChangePassword()).isZero();
        assertThat(other.getRevokedAt()).isNotNull();
        verify(sessionMapper).update(other);
    }

    @Test
    void 原密码错误返回1014且弱新密码返回1006() {
        AuthContext.set(new AuthContext.Principal(1L, 9L, "admin", "ADMIN", true, false));
        assertThatThrownBy(() -> service.changePassword(new ChangePasswordRequest("bad", "Admin12345")))
                .isInstanceOf(BizException.class).extracting("code").isEqualTo(1014);
        assertThatThrownBy(() -> service.changePassword(new ChangePasswordRequest("123456", "123456")))
                .isInstanceOf(BizException.class).extracting("code").isEqualTo(1006);
        service.changePassword(new ChangePasswordRequest("123456", "Admin12345"));
        assertThat(encoder.matches("Admin12345", user.getPasswordHash())).isTrue();
    }

    @Test
    void 退出幂等撤销当前会话() {
        SysLoginSession session = new SysLoginSession();
        session.setId(9L);
        session.setUserId(1L);
        when(sessionMapper.selectOneByQuery(any())).thenReturn(session);
        service.logout("token");
        assertThat(session.getRevokedAt()).isNotNull();
        service.logout("token");
        verify(sessionMapper).update(session);
    }
}

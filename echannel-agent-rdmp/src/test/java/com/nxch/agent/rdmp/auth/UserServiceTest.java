package com.nxch.agent.rdmp.auth;

import com.mybatisflex.core.paginate.Page;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.rdmp.dto.AuthDtos.UserSummary;
import com.nxch.agent.rdmp.dto.UserDtos.CreateUserRequest;
import com.nxch.agent.rdmp.dto.UserDtos.ResetPasswordRequest;
import com.nxch.agent.rdmp.dto.UserDtos.UpdateUserRequest;
import com.nxch.agent.rdmp.dto.UserDtos.UserStatusRequest;
import com.nxch.agent.rdmp.entity.SysUser;
import com.nxch.agent.rdmp.mapper.SysUserMapper;
import com.nxch.agent.rdmp.service.AuthService;
import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.service.ConflictBizException;
import com.nxch.agent.rdmp.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserServiceTest {

    private SysUserMapper userMapper;
    private AuthService authService;
    private PasswordEncoder encoder;
    private UserService service;

    @BeforeEach
    void setup() {
        TraceContext.set("trace-test", null, "admin");
        userMapper = mock(SysUserMapper.class);
        authService = mock(AuthService.class);
        encoder = new BCryptPasswordEncoder(4);
        service = new UserService(userMapper, authService, encoder);
    }

    @Test
    void 分页结果不含密码哈希() {
        SysUser u = user("admin", "ADMIN", 1);
        Page<SysUser> page = mock(Page.class);
        when(page.getTotalRow()).thenReturn(1L);
        when(page.getPageNumber()).thenReturn(1L);
        when(page.getPageSize()).thenReturn(20L);
        when(page.getRecords()).thenReturn(List.of(u));
        when(userMapper.paginate(any(Integer.class), any(Integer.class),
                any(com.mybatisflex.core.query.QueryWrapper.class))).thenReturn(page);

        PageResult<UserSummary> result = service.page("adm", 1, "ADMIN", 1, 20);
        assertThat(result.total()).isEqualTo(1);
        assertThat(result.records()).hasSize(1);
        assertThat(result.records().get(0).username()).isEqualTo("admin");
    }

    @Test
    void 创建用户校验重复与弱密码() {
        when(authService.findByUsername("alice")).thenReturn(null);
        UserSummary created = service.create(new CreateUserRequest("alice", "爱丽丝", "USER", "Alice12345"));
        assertThat(created.username()).isEqualTo("alice");
        assertThat(created.mustChangePassword()).isTrue();
        verify(userMapper).insert(any());

        when(authService.findByUsername("admin")).thenReturn(user("admin", "ADMIN", 1));
        doThrow(new BizException(1017, "登录名已存在")).when(userMapper).insert(any());
        when(authService.findByUsername("admin")).thenReturn(null);
        assertThatThrownBy(() -> service.create(new CreateUserRequest("admin", "管理员", "ADMIN", "Admin12345")))
                .isInstanceOf(BizException.class).extracting("code").isEqualTo(1017);
        assertThatThrownBy(() -> service.create(new CreateUserRequest("bob", "鲍勃", "USER", "123456")))
                .isInstanceOf(BizException.class).extracting("code").isEqualTo(1006);
        assertThatThrownBy(() -> service.create(new CreateUserRequest("bob", "鲍勃", "ROOT", "Root12345")))
                .isInstanceOf(BizException.class).extracting("code").isEqualTo(1006);
    }

    @Test
    void 版本冲突返回409异常且最后管理员保护生效() {
        SysUser admin = user("admin", "ADMIN", 1);
        when(userMapper.selectOneById(1L)).thenReturn(admin);
        assertThatThrownBy(() -> service.update(1L, new UpdateUserRequest(99, "管理员", "ADMIN", 1)))
                .isInstanceOf(ConflictBizException.class).extracting("code").isEqualTo(1005);

        when(userMapper.selectCountByQuery(any())).thenReturn(0L);
        assertThatThrownBy(() -> service.update(1L, new UpdateUserRequest(1, "管理员", "USER", 1)))
                .isInstanceOf(BizException.class).extracting("code").isEqualTo(1018);
        assertThatThrownBy(() -> service.setStatus(1L, new UserStatusRequest(1, 0)))
                .isInstanceOf(BizException.class).extracting("code").isEqualTo(1018);
        verify(userMapper, never()).update(any());
    }

    @Test
    void 停用与重置密码撤销会话() {
        SysUser alice = user("alice", "USER", 1);
        alice.setId(2L);
        when(userMapper.selectOneById(2L)).thenReturn(alice);

        service.setStatus(2L, new UserStatusRequest(1, 0));
        assertThat(alice.getStatus()).isZero();
        verify(authService).revokeAll(2L, null);

        service.resetPassword(2L, new ResetPasswordRequest("Reset12345"));
        assertThat(encoder.matches("Reset12345", alice.getPasswordHash())).isTrue();
        assertThat(alice.getMustChangePassword()).isEqualTo(1);
    }

    private static SysUser user(String username, String role, int status) {
        SysUser u = new SysUser();
        u.setId(1L);
        u.setUsername(username);
        u.setDisplayName(username);
        u.setRole(role);
        u.setStatus(status);
        u.setVersion(1);
        u.setMustChangePassword(1);
        u.setPasswordHash("stored-hash");
        return u;
    }
}

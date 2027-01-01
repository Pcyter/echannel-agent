package com.nxch.agent.rdmp.auth;

import com.nxch.agent.rdmp.config.AuthProperties;
import com.nxch.agent.rdmp.entity.SysUser;
import com.nxch.agent.rdmp.mapper.SysUserMapper;
import com.nxch.agent.rdmp.service.UserInitializer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserInitializerTest {

    @Test
    void 六个内置账号回填初始哈希且已有哈希不覆盖() {
        SysUserMapper mapper = mock(SysUserMapper.class);
        PasswordEncoder encoder = new BCryptPasswordEncoder(4);
        AuthProperties properties = new AuthProperties();
        properties.setAdminInitialPassword("AdminCustom1");
        UserInitializer initializer = new UserInitializer(mapper, encoder, properties);

        List<String> names = List.of("admin", "user01", "user02", "user03", "user04", "user05");
        when(mapper.selectOneByQuery(any())).thenAnswer(invocation -> {
            SysUser u = new SysUser();
            u.setUsername("placeholder");
            return u;
        });
        initializer.run(null);
        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(mapper, times(6)).update(captor.capture());
        assertThat(captor.getAllValues()).hasSize(6);
        assertThat(encoder.matches("AdminCustom1", captor.getAllValues().get(0).getPasswordHash())).isTrue();
        for (int i = 1; i < 6; i++) {
            assertThat(encoder.matches("123456", captor.getAllValues().get(i).getPasswordHash())).isTrue();
        }

        SysUser already = new SysUser();
        already.setUsername("admin");
        already.setPasswordHash(encoder.encode("Changed9999"));
        already.setMustChangePassword(0);
        when(mapper.selectOneByQuery(any())).thenReturn(already);
        initializer.run(null);
        verify(mapper, times(6)).update(any());
        verify(mapper, never()).insert(any());
    }

    @Test
    void 缺少占位行不重复创建() {
        SysUserMapper mapper = mock(SysUserMapper.class);
        UserInitializer initializer = new UserInitializer(mapper, new BCryptPasswordEncoder(4), new AuthProperties());
        when(mapper.selectOneByQuery(any())).thenReturn(null);
        initializer.run(null);
        verify(mapper, never()).insert(any());
        verify(mapper, never()).update(any());
    }
}

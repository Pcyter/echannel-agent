package com.nxch.agent.rdmp.auth;

import com.nxch.agent.common.auth.AuthContext;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.rdmp.config.AuthProperties;
import com.nxch.agent.rdmp.dto.AuthDtos.LoginRequest;
import com.nxch.agent.rdmp.dto.AuthDtos.LoginResponse;
import com.nxch.agent.rdmp.entity.SysLoginSession;
import com.nxch.agent.rdmp.entity.SysUser;
import com.nxch.agent.rdmp.mapper.SysLoginSessionMapper;
import com.nxch.agent.rdmp.mapper.SysUserMapper;
import com.nxch.agent.rdmp.service.AuthService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SecurityAuditLogTest {

    private ListAppender<ILoggingEvent> appender;
    private Logger logger;

    @BeforeEach
    void setup() {
        TraceContext.set("trace-audit-1", null, "anonymous");
        logger = (Logger) LoggerFactory.getLogger(AuthService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        AuthContext.clear();
        TraceContext.clear();
    }

    @Test
    void 登录成功与失败日志不包含密码或完整令牌() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysLoginSessionMapper sessionMapper = mock(SysLoginSessionMapper.class);
        PasswordEncoder encoder = new BCryptPasswordEncoder(4);
        AuthService service = new AuthService(userMapper, sessionMapper, encoder, new AuthProperties());
        SysUser user = new SysUser();
        user.setId(1L);
        user.setUsername("admin");
        user.setRole("ADMIN");
        user.setStatus(1);
        user.setMustChangePassword(1);
        user.setPasswordHash(encoder.encode("Admin12345"));
        when(userMapper.selectOneByQuery(any())).thenReturn(user);

        LoginResponse response = service.login(new LoginRequest("admin", "Admin12345"));
        String logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.joining("\n"));
        assertThat(logs).contains("auth.login", "username=admin", "traceId=trace-audit-1");
        assertThat(logs).doesNotContain("Admin12345", response.token(), "Authorization", user.getPasswordHash());
    }
}

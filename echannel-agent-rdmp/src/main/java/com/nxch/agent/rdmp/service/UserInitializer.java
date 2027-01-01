package com.nxch.agent.rdmp.service;

import com.mybatisflex.core.query.QueryWrapper;
import com.nxch.agent.rdmp.config.AuthProperties;
import com.nxch.agent.rdmp.entity.SysUser;
import com.nxch.agent.rdmp.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.List;

/** 内置账号初始化：仅为空哈希占位行回填 BCrypt，已有哈希一律不覆盖。 */
@Component
@Slf4j
@RequiredArgsConstructor
public class UserInitializer implements ApplicationRunner {

    private static final List<String> BUILTIN_USERS =
            List.of("admin", "user01", "user02", "user03", "user04", "user05");
    private static final String DEFAULT_PASSWORD = "123456";

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuthProperties properties;

    @Override
    public void run(ApplicationArguments args) {
        for (String username : BUILTIN_USERS) {
            SysUser user = userMapper.selectOneByQuery(
                    QueryWrapper.create().where("username = ?", username));
            if (user == null) {
                continue;
            }
            if (user.getPasswordHash() != null && !user.getPasswordHash().isBlank()) {
                continue;
            }
            String raw = "admin".equals(username) ? properties.getAdminInitialPassword() : DEFAULT_PASSWORD;
            user.setPasswordHash(passwordEncoder.encode(raw));
            user.setMustChangePassword(1);
            userMapper.update(user);
            log.info("user.init username={} role={} passwordInitialized=true", username, user.getRole());
        }
    }
}

package com.nxch.agent.rdmp.service;

import com.mybatisflex.core.query.QueryWrapper;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.common.auth.TokenVerifier;
import com.nxch.agent.rdmp.config.AuthProperties;
import com.nxch.agent.rdmp.config.PasswordPolicy;
import com.nxch.agent.rdmp.dto.AuthDtos.ChangePasswordRequest;
import com.nxch.agent.rdmp.dto.AuthDtos.LoginRequest;
import com.nxch.agent.rdmp.dto.AuthDtos.LoginResponse;
import com.nxch.agent.rdmp.dto.AuthDtos.UserSummary;
import com.nxch.agent.rdmp.entity.SysLoginSession;
import com.nxch.agent.rdmp.entity.SysUser;
import com.nxch.agent.rdmp.mapper.SysLoginSessionMapper;
import com.nxch.agent.rdmp.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/**
 * 登录、会话与本人密码服务（add-rdmp-user-auth）。
 * 4b.1 起同时充当 common {@code TokenVerifier} 的 rdmp 本地实现（verifyBearer 委托既有校验）。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class AuthService implements TokenVerifier {

    /** TokenVerifier 契约：直接复用本地 Bearer 会话校验，行为与迁移前逐字一致。 */
    @Override
    public AuthContext.Principal verifyBearer(String token, boolean logout) {
        return authenticateBearer(token, logout);
    }


    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String DUMMY_SECRET = "timing-equalizer-placeholder";

    private final SysUserMapper userMapper;
    private final SysLoginSessionMapper sessionMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuthProperties properties;

    @Transactional
    public LoginResponse login(LoginRequest request) {
        String username = request.username() == null ? "" : request.username().trim();
        String password = request.password() == null ? "" : request.password();
        SysUser user = findByUsername(username);
        String hash = user == null || isBlank(user.getPasswordHash())
                ? passwordEncoder.encode(DUMMY_SECRET)
                : user.getPasswordHash();
        boolean matched = passwordEncoder.matches(password, hash);
        if (user == null || !matched) {
            log.warn("auth.login username={} result=failed reason=credentials traceId={}", username, traceId());
            throw new BizException(1011, "登录名或密码错误");
        }
        if (!isEnabled(user)) {
            log.warn("auth.login username={} result=rejected reason=disabled traceId={}", username, traceId());
            throw new BizException(1012, "账号已停用");
        }

        String token = newToken();
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = now.plusHours(properties.getSessionTtlHours());
        SysLoginSession session = new SysLoginSession();
        session.setUserId(user.getId());
        session.setTokenHash(sha256(token));
        session.setExpiresAt(expiresAt);
        sessionMapper.insert(session);

        user.setLastLoginAt(now);
        userMapper.update(user);
        log.info("auth.login username={} userId={} result=success traceId={}", username, user.getId(), traceId());
        SysUser latest = userMapper.selectOneById(user.getId());
        return new LoginResponse(token, "Bearer", expiresAt, summary(latest != null ? latest : user));
    }

    /** 解析 Bearer Token；logout 允许已撤销但未过期的会话以保持退出幂等。 */
    public AuthContext.Principal authenticateBearer(String token, boolean allowRevokedForLogout) {
        if (token == null || token.isBlank()) {
            return null;
        }
        SysLoginSession session = sessionMapper.selectOneByQuery(
                QueryWrapper.create().where("token_hash = ?", sha256(token)));
        if (session == null || session.getExpiresAt() == null
                || !session.getExpiresAt().isAfter(LocalDateTime.now())) {
            return null;
        }
        if (!allowRevokedForLogout && session.getRevokedAt() != null) {
            return null;
        }
        SysUser user = userMapper.selectOneById(session.getUserId());
        if (user == null || !isEnabled(user) || isBlank(user.getPasswordHash())) {
            return null;
        }
        return new AuthContext.Principal(user.getId(), session.getId(), user.getUsername(),
                user.getRole(), mustChange(user), false);
    }

    @Transactional
    public void logout(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        SysLoginSession session = sessionMapper.selectOneByQuery(
                QueryWrapper.create().where("token_hash = ?", sha256(token)));
        if (session != null && session.getRevokedAt() == null) {
            session.setRevokedAt(LocalDateTime.now());
            sessionMapper.update(session);
        }
        String username = AuthContext.operator();
        log.info("auth.logout username={} result=success traceId={}", username, traceId());
    }

    public UserSummary me() {
        AuthContext.Principal principal = requirePrincipal();
        SysUser user = userMapper.selectOneById(principal.userId());
        if (user == null) {
            throw new BizException(1013, "请先登录");
        }
        return summary(user);
    }

    @Transactional
    public void changePassword(ChangePasswordRequest request) {
        AuthContext.Principal principal = requirePrincipal();
        SysUser user = userMapper.selectOneById(principal.userId());
        if (user == null || !isEnabled(user)) {
            throw new BizException(1013, "请先登录");
        }
        if (!passwordEncoder.matches(request.oldPassword(), user.getPasswordHash())) {
            log.warn("auth.change-password username={} result=failed reason=old-password traceId={}",
                    user.getUsername(), traceId());
            throw new BizException(1014, "原密码不正确");
        }
        PasswordPolicy.requireValid(request.newPassword());
        if (passwordEncoder.matches(request.newPassword(), user.getPasswordHash())) {
            throw new BizException(1006, "新密码不能与原密码相同");
        }
        user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        user.setMustChangePassword(0);
        user.setUpdatedBy(user.getUsername());
        userMapper.update(user);
        revokeAll(user.getId(), principal.sessionId());
        log.info("auth.change-password username={} userId={} result=success traceId={}",
                user.getUsername(), user.getId(), traceId());
    }

    /** 撤销指定用户全部会话；exceptSessionId 非空时保留当前改密会话。 */
    public void revokeAll(Long userId, Long exceptSessionId) {
        QueryWrapper qw = QueryWrapper.create().where("user_id = ? AND revoked_at IS NULL", userId);
        if (exceptSessionId != null) {
            qw.and("id <> ?", exceptSessionId);
        }
        List<SysLoginSession> sessions = sessionMapper.selectListByQuery(qw);
        LocalDateTime now = LocalDateTime.now();
        for (SysLoginSession session : sessions) {
            session.setRevokedAt(now);
            sessionMapper.update(session);
        }
    }

    public SysUser findByUsername(String username) {
        return userMapper.selectOneByQuery(QueryWrapper.create().where("username = ?", username));
    }

    public static UserSummary summary(SysUser user) {
        return new UserSummary(user.getId(), user.getUsername(), user.getDisplayName(), user.getRole(),
                user.getStatus(), mustChange(user), user.getVersion(), user.getLastLoginAt(), user.getCreatedAt());
    }

    public static boolean mustChange(SysUser user) {
        return user.getMustChangePassword() != null && user.getMustChangePassword() == 1;
    }

    public static boolean isEnabled(SysUser user) {
        return user.getStatus() != null && user.getStatus() == 1;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static AuthContext.Principal requirePrincipal() {
        AuthContext.Principal principal = AuthContext.get();
        if (principal == null) {
            throw new BizException(1013, "请先登录");
        }
        return principal;
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String sha256(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static String traceId() {
        return TraceContext.traceIdOr("-");
    }
}

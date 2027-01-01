package com.nxch.agent.rdmp.service;

import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.rdmp.config.PasswordPolicy;
import com.nxch.agent.rdmp.dto.AuthDtos.UserSummary;
import com.nxch.agent.rdmp.dto.UserDtos.CreateUserRequest;
import com.nxch.agent.rdmp.dto.UserDtos.ResetPasswordRequest;
import com.nxch.agent.rdmp.dto.UserDtos.UpdateUserRequest;
import com.nxch.agent.rdmp.dto.UserDtos.UserStatusRequest;
import com.nxch.agent.rdmp.entity.SysUser;
import com.nxch.agent.rdmp.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static com.nxch.agent.rdmp.entity.table.SysUserTableDef.SYS_USER;

/** 管理员用户管理服务（add-rdmp-user-auth）。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class UserService {

    private static final Set<String> ROLES = Set.of("ADMIN", "USER");

    private final SysUserMapper userMapper;
    private final AuthService authService;
    private final PasswordEncoder passwordEncoder;

    public PageResult<UserSummary> page(String keyword, Integer status, String role, int page, int size) {
        int p = Math.max(page, 1);
        int s = size <= 0 ? 20 : Math.min(size, 100);
        QueryWrapper qw = QueryWrapper.create();
        if (keyword != null && !keyword.isBlank()) {
            String kw = "%" + keyword.trim() + "%";
            qw.and("(username LIKE ? OR display_name LIKE ?)", kw, kw);
        }
        if (status != null) {
            qw.and(SYS_USER.STATUS.eq(status));
        }
        if (role != null && !role.isBlank()) {
            qw.and(SYS_USER.ROLE.eq(role.trim()));
        }
        qw.orderBy(SYS_USER.ID.desc());
        Page<SysUser> result = userMapper.paginate(p, s, qw);
        List<UserSummary> records = result.getRecords().stream().map(AuthService::summary).toList();
        return new PageResult<>(result.getTotalRow(), (int) result.getPageNumber(),
                (int) result.getPageSize(), records);
    }

    @Transactional
    public UserSummary create(CreateUserRequest request) {
        String username = request.username() == null ? "" : request.username().trim();
        if (!username.matches("[A-Za-z0-9_.-]{2,64}")) {
            throw new BizException(1006, "登录名须为 2–64 位字母、数字、下划线、点或中划线");
        }
        requireRole(request.role());
        PasswordPolicy.requireValid(request.password());
        if (authService.findByUsername(username) != null) {
            throw new BizException(1017, "登录名已存在");
        }
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setDisplayName(request.displayName().trim());
        user.setRole(request.role().trim());
        user.setStatus(1);
        user.setMustChangePassword(1);
        user.setVersion(1);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setCreatedBy("admin");
        user.setUpdatedBy("admin");
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            throw new BizException(1017, "登录名已存在");
        }
        log.info("user.create username={} role={} operator={} traceId={}",
                username, user.getRole(), TraceContext.userIdOr("anonymous"), traceId());
        return AuthService.summary(user);
    }

    @Transactional
    public UserSummary update(long id, UpdateUserRequest request) {
        SysUser user = requireUser(id);
        checkVersion(request.version(), user.getVersion());
        requireRole(request.role());
        requireStatus(request.status());
        ensureLastAdmin(user, request.role().trim(), request.status());
        user.setDisplayName(request.displayName().trim());
        user.setRole(request.role().trim());
        user.setStatus(request.status());
        user.setUpdatedBy(TraceContext.userIdOr("anonymous"));
        userMapper.update(user);
        if (!AuthService.isEnabled(user)) {
            authService.revokeAll(user.getId(), null);
        }
        log.info("user.update username={} role={} status={} operator={} traceId={}",
                user.getUsername(), user.getRole(), user.getStatus(), TraceContext.userIdOr("anonymous"), traceId());
        // MyBatis-Flex 乐观锁在数据库侧递增 version，回读最新行避免返回旧版本号
        return AuthService.summary(requireUser(id));
    }

    @Transactional
    public UserSummary setStatus(long id, UserStatusRequest request) {
        SysUser user = requireUser(id);
        checkVersion(request.version(), user.getVersion());
        requireStatus(request.status());
        ensureLastAdmin(user, user.getRole(), request.status());
        user.setStatus(request.status());
        user.setUpdatedBy(TraceContext.userIdOr("anonymous"));
        userMapper.update(user);
        if (request.status() != 1) {
            authService.revokeAll(user.getId(), null);
        }
        log.info("user.status username={} status={} operator={} traceId={}",
                user.getUsername(), request.status(), TraceContext.userIdOr("anonymous"), traceId());
        return AuthService.summary(requireUser(id));
    }

    @Transactional
    public void resetPassword(long id, ResetPasswordRequest request) {
        SysUser user = requireUser(id);
        PasswordPolicy.requireValid(request.password());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setMustChangePassword(1);
        user.setUpdatedBy(TraceContext.userIdOr("anonymous"));
        userMapper.update(user);
        authService.revokeAll(user.getId(), null);
        log.info("user.reset-password username={} operator={} traceId={}",
                user.getUsername(), TraceContext.userIdOr("anonymous"), traceId());
    }

    private SysUser requireUser(long id) {
        SysUser user = userMapper.selectOneById(id);
        if (user == null) {
            throw new BizException(1001, "用户不存在");
        }
        return user;
    }

    private void ensureLastAdmin(SysUser user, String newRole, int newStatus) {
        if (AuthService.isEnabled(user) && "ADMIN".equals(user.getRole())
                && (!"ADMIN".equals(newRole) || newStatus != 1)) {
            long otherAdmins = userMapper.selectCountByQuery(
                    QueryWrapper.create().where("role = 'ADMIN' AND status = 1 AND id <> ?", user.getId()));
            if (otherAdmins == 0) {
                throw new BizException(1018, "系统必须保留至少一个启用管理员");
            }
        }
    }

    private static void checkVersion(Integer expected, Integer actual) {
        if (expected == null || !expected.equals(actual)) {
            throw new ConflictBizException(1005, "数据已被他人修改，请刷新");
        }
    }

    private static void requireRole(String role) {
        if (role == null || !ROLES.contains(role.trim())) {
            throw new BizException(1006, "角色仅支持 ADMIN 或 USER");
        }
    }

    private static void requireStatus(Integer status) {
        if (status == null || (status != 0 && status != 1)) {
            throw new BizException(1006, "状态仅支持 0（停用）或 1（启用）");
        }
    }

    private static String traceId() {
        return TraceContext.traceIdOr("-");
    }
}

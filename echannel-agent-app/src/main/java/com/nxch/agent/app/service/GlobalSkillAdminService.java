package com.nxch.agent.app.service;

import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.common.auth.AuthDeniedException;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.skill.GlobalSkillStore;
import com.nxch.agent.runtime.skill.SkillAuditLogger;
import com.nxch.agent.runtime.skill.SkillEntry;
import com.nxch.agent.runtime.skill.SkillModels;
import com.nxch.agent.runtime.skill.SkillPackageValidator;
import com.nxch.agent.runtime.skill.SkillValidationResult;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * 全局技能管理员业务（任务 4b.4）：ADMIN 维护接口的鉴权、落盘与审计句柄。
 * 角色门禁统一在 {@link #requireAdmin(AuthContext.Principal)}——ADMIN 放行、
 * USER 拒绝（1016）、内部通道（role=INTERNAL，trustedInternal）放行维护写；
 * 过滤器仅负责建立 {@link AuthContext}（Bearer 或内部 token 二选一）。
 * 本服务同时管业务校验（配额、同名 409、包校验）与审计（source=GLOBAL_UPLOAD/DELETE）。
 */
@Service
@RequiredArgsConstructor
public class GlobalSkillAdminService {

    private final GlobalSkillStore globalStore;
    private final SkillPackageValidator validator;
    private final SkillAuditLogger audit;
    private final AgentProperties properties;

    /** admin 身份（过滤器已建立 AuthContext）：内部通道放行维护写。 */
    public void requireAdmin(AuthContext.Principal principal) {
        if (principal == null) {
            throw new AuthDeniedException(1013, "请先登录");
        }
        boolean admin = "ADMIN".equals(principal.role()) || "INTERNAL".equals(principal.role());
        if (!admin) {
            throw new AuthDeniedException(1016, "无权限访问该资源");
        }
    }

    /** 上传全局技能（单 md 或 zip）；同名 409 二次确认后原子覆盖。 */
    public SkillModels.UserSkillSummary upload(String operator, String fileName, byte[] bytes, boolean overwrite) {
        requireAdmin(AuthContext.get());
        SkillValidationResult r = fileName != null && fileName.toLowerCase().endsWith(".zip")
                ? validator.validateZip(bytes)
                : validator.validateSingleMd(fileName, bytes);
        if (!r.isValid()) {
            audit.record(operator, null, "GLOBAL_UPLOAD", TraceContext.traceIdOr("-"), "REJECTED", r.getErrorCode());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    r.getErrorCode() + "：" + UserSkillService.plainReason(r.getErrorCode()));
        }
        String name = r.getSkillName();
        SkillEntry existing = globalStore.loadGlobal(name);
        if (existing != null && !overwrite) {
            throw new UserSkillService.SkillNameConflictException(summary(existing));
        }
        if (existing == null && globalStore.listGlobal().size() >= properties.userSkills().maxSkillsGlobal()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "全局技能数量已达上限（" + properties.userSkills().maxSkillsGlobal() + "）");
        }
        globalStore.saveGlobalAtomic(name, r.getFiles());
        audit.record(operator, name, "GLOBAL_UPLOAD", TraceContext.traceIdOr("-"), "SUCCESS", null);
        return summary(globalStore.loadGlobal(name));
    }

    /** 全局列表（停用的也返回，admin 可见全貌）。 */
    public List<SkillModels.UserSkillSummary> listGlobal() {
        requireAdmin(AuthContext.get());
        return globalStore.listGlobal().stream().map(this::summary).toList();
    }

    public SkillModels.UserSkillDetail detail(String name) {
        requireAdmin(AuthContext.get());
        SkillEntry e = globalStore.loadGlobal(name);
        if (e == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "全局技能不存在：" + name);
        }
        return new SkillModels.UserSkillDetail(e.name(), e.description(), e.version(), e.enabled(),
                e.updatedAtMillis(), e.content(), e.resourcePaths(), SkillModels.Source.GLOBAL);
    }

    public void setEnabled(String operator, String name, boolean enabled) {
        requireAdmin(AuthContext.get());
        if (globalStore.loadGlobal(name) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "全局技能不存在：" + name);
        }
        globalStore.setGlobalEnabled(name, enabled);
        audit.record(operator, name, "GLOBAL_UPLOAD", TraceContext.traceIdOr("-"), "SUCCESS", null);
    }

    public void delete(String operator, String name, boolean confirm) {
        requireAdmin(AuthContext.get());
        if (!confirm) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请携带 confirm=true 确认删除");
        }
        if (globalStore.loadGlobal(name) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "全局技能不存在：" + name);
        }
        globalStore.deleteGlobal(name);
        audit.record(operator, name, "GLOBAL_DELETE", TraceContext.traceIdOr("-"), "SUCCESS", null);
    }

    private SkillModels.UserSkillSummary summary(SkillEntry e) {
        return new SkillModels.UserSkillSummary(e.name(), e.description(), e.version(),
                e.enabled(), e.updatedAtMillis(), e.resourcePaths(), SkillModels.Source.GLOBAL);
    }
}

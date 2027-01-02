package com.nxch.agent.app.service;

import com.nxch.agent.common.auth.AuthDeniedException;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.runtime.skill.GlobalSkillStore;
import com.nxch.agent.runtime.skill.SkillAuditLogger;
import com.nxch.agent.runtime.skill.SkillEntry;
import com.nxch.agent.runtime.skill.SkillModels;
import com.nxch.agent.runtime.skill.SkillPackageValidator;
import com.nxch.agent.runtime.skill.SkillValidationResult;
import com.nxch.agent.runtime.skill.UserSkillStore;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户技能业务（任务 4.3）：上传校验 → 同名冲突 → 原子落盘 → 审计（source=UPLOAD）。
 * 身份只取 {@link TraceContext}（网关注入的 X-User-Id），不接受参数传入的目标 userId；
 * 匿名身份直接 401 且零写入。
 */
@Service
@RequiredArgsConstructor
public class UserSkillService {

    private final UserSkillStore userStore;
    private final GlobalSkillStore globalStore;
    private final SkillPackageValidator validator;
    private final SkillAuditLogger audit;

    /** 上传（单 md 或 zip）。同名冲突时返回 409 并携带现有版本摘要供前端二次确认。 */
    public SkillModels.UserSkillSummary upload(String userId, String fileName, byte[] bytes, boolean overwrite) {
        requireRealUser(userId);
        SkillValidationResult r = fileName != null && fileName.toLowerCase().endsWith(".zip")
                ? validator.validateZip(bytes)
                : validator.validateSingleMd(fileName, bytes);
        if (!r.isValid()) {
            audit.record(userId, null, "UPLOAD", TraceContext.traceIdOr("-"), "REJECTED", r.getErrorCode());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    r.getErrorCode() + "：" + plainReason(r.getErrorCode()));
        }
        String name = r.getSkillName();
        SkillEntry existing = userStore.load(userId, name);
        if (existing != null && !overwrite) {
            throw new SkillNameConflictException(summaryOf(existing, SkillModels.Source.PERSONAL));
        }
        userStore.saveAtomic(userId, name, r.getFiles());
        audit.record(userId, name, "UPLOAD", TraceContext.traceIdOr("-"), "SUCCESS", null);
        return summaryOf(userStore.load(userId, name), SkillModels.Source.PERSONAL);
    }

    /** 生效视图列表：全局 ∪ 个人，同名个人覆盖（EFFECTIVE）。 */
    public List<SkillModels.UserSkillSummary> listEffective(String userId) {
        requireRealUser(userId);
        Map<String, SkillEntry> merged = new LinkedHashMap<>();
        for (SkillEntry e : globalStore.listGlobal()) {
            if (e.enabled()) {
                merged.put(e.name(), e); // 停用的全局技能不再对任何用户生效
            }
        }
        for (SkillEntry e : userStore.list(userId)) {
            merged.put(e.name(), e);
        }
        List<SkillModels.UserSkillSummary> out = new ArrayList<>();
        for (SkillEntry e : merged.values()) {
            out.add(summaryOf(e, sourceOf(e.name(), userId)));
        }
        return out;
    }

    /** 详情（默认生效版；source 可指定 personal/global）。 */
    public SkillModels.UserSkillDetail detail(String userId, String name, String source) {
        requireRealUser(userId);
        SkillEntry entry = resolve(userId, name, source);
        if (entry == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "技能不存在：" + name);
        }
        return new SkillModels.UserSkillDetail(entry.name(), entry.description(), entry.version(),
                entry.enabled(), entry.updatedAtMillis(), entry.content(), entry.resourcePaths(),
                sourceOf(entry.name(), userId));
    }

    /** fork 全局技能为个人副本（整目录复制，全局零变化）。 */
    public SkillModels.UserSkillSummary fork(String userId, String name) {
        requireRealUser(userId);
        if (globalStore.loadGlobal(name) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "全局技能不存在：" + name);
        }
        Map<String, byte[]> files = globalStore.readSkillFiles(null, name);
        SkillValidationResult r = validator.validateSkillFiles(files);
        if (!r.isValid() || files.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "全局技能未通过安全校验，fork 已取消");
        }
        userStore.saveAtomic(userId, name, files);
        audit.record(userId, name, "CHAT_FORK", TraceContext.traceIdOr("-"), "SUCCESS", null);
        return summaryOf(userStore.load(userId, name), SkillModels.Source.EFFECTIVE);
    }

    /** 启停。 */
    public void setEnabled(String userId, String name, boolean enabled) {
        requireRealUser(userId);
        if (userStore.load(userId, name) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "技能不存在：" + name);
        }
        userStore.setEnabled(userId, name, enabled);
        audit.record(userId, name, "UPLOAD", TraceContext.traceIdOr("-"), "SUCCESS", null);
    }

    /** 删除（需 confirm=true；移入 trash 可恢复）。 */
    public void delete(String userId, String name, boolean confirm) {
        requireRealUser(userId);
        if (!confirm) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请携带 confirm=true 确认删除");
        }
        if (userStore.load(userId, name) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "技能不存在：" + name);
        }
        userStore.delete(userId, name);
        audit.record(userId, name, "UPLOAD", TraceContext.traceIdOr("-"), "SUCCESS", null);
    }

    // ---- 公共小工具 ----

    static void requireRealUser(String userId) {
        if (userId == null || userId.isBlank() || "anonymous".equals(userId)) {
            throw new AuthDeniedException(1013, "请先登录");
        }
    }

    private SkillEntry resolve(String userId, String name, String source) {
        SkillEntry personal = userStore.load(userId, name);
        SkillEntry global = globalStore.loadGlobal(name);
        String src = source == null ? "effective" : source.toLowerCase();
        return switch (src) {
            case "personal" -> personal;
            case "global" -> global;
            default -> personal != null ? personal : global;
        };
    }

    private SkillModels.Source sourceOf(String name, String userId) {
        boolean personal = userStore.load(userId, name) != null;
        boolean global = globalStore.loadGlobal(name) != null;
        if (personal && global) {
            return SkillModels.Source.EFFECTIVE;
        }
        return personal ? SkillModels.Source.PERSONAL : SkillModels.Source.GLOBAL;
    }

    private SkillModels.UserSkillSummary summaryOf(SkillEntry e, SkillModels.Source source) {
        return new SkillModels.UserSkillSummary(e.name(), e.description(), e.version(),
                e.enabled(), e.updatedAtMillis(), e.resourcePaths(), source);
    }

    /** 同名冲突：携带现有版本摘要（名称、描述、更新时间）供前端确认覆盖。 */
    public static class SkillNameConflictException extends ResponseStatusException {
        public final SkillModels.UserSkillSummary existing;

        public SkillNameConflictException(SkillModels.UserSkillSummary existing) {
            super(HttpStatus.CONFLICT, "同名技能已存在");
            this.existing = existing;
        }
    }

    /** 错误码 → 面向用户的一句话（不含内部类名/路径）。 */
    static String plainReason(String errorCode) {
        if (errorCode == null) {
            return "技能包不合法";
        }
        return errorCode.contains("：") ? errorCode.substring(errorCode.indexOf('：') + 1) : errorCode;
    }
}

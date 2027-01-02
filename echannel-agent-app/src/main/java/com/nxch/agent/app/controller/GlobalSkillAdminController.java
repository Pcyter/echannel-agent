package com.nxch.agent.app.controller;

import com.nxch.agent.app.dto.SkillDtos.SetEnabledRequest;
import com.nxch.agent.app.dto.SkillDtos.SkillDetailView;
import com.nxch.agent.app.dto.SkillDtos.SkillSummaryView;
import com.nxch.agent.app.dto.SkillDtos.UploadView;
import com.nxch.agent.app.service.GlobalSkillAdminService;
import com.nxch.agent.app.service.UserSkillService.SkillNameConflictException;
import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.common.auth.AuthContext;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

/**
 * 全局技能管理员接口（任务 4b.4，{@code /api/v1/admin/skills}，经网关
 * {@code /api/agent/api/v1/admin/skills/**}）：Bearer/内部 token 由 {@code AdminSkillsAuthFilter}
 * 强制校验；角色门禁在 {@code GlobalSkillAdminService.requireAdmin}——ADMIN 放行、
 * USER 拒绝（1016）、内部通道（role=INTERNAL，trustedInternal）放行维护写（任务 4b.3 验证场景）。
 * 落盘走全局配额、同名 409 二次确认与审计 GLOBAL_*。
 */
@RestController
@RequestMapping("/api/v1/admin/skills")
@RequiredArgsConstructor
public class GlobalSkillAdminController {

    private final GlobalSkillAdminService adminService;

    @PostMapping("/uploads")
    public ResponseEntity<ApiResponse<UploadView>> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(name = "overwrite", required = false, defaultValue = "false") boolean overwrite) throws IOException {
        String operator = AuthContext.operator();
        try {
            SkillSummaryView summary = SkillSummaryView.from(
                    adminService.upload(operator, file.getOriginalFilename(), file.getBytes(), overwrite));
            return ResponseEntity.ok(ApiResponse.ok(new UploadView(
                    summary.name(), summary.description(), overwrite, summary.source())));
        } catch (SkillNameConflictException e) {
            SkillSummaryView existing = SkillSummaryView.from(e.existing);
            return ResponseEntity.status(409).body(ApiResponse.fail(409,
                    "同名全局技能已存在：" + existing.name() + "（" + existing.description() + "），确认覆盖请带 overwrite=true"));
        }
    }

    @GetMapping
    public ApiResponse<List<SkillSummaryView>> list() {
        return ApiResponse.ok(adminService.listGlobal().stream().map(SkillSummaryView::from).toList());
    }

    @GetMapping("/{name}")
    public ApiResponse<SkillDetailView> detail(@PathVariable String name) {
        return ApiResponse.ok(SkillDetailView.from(adminService.detail(name)));
    }

    /** 停用后全用户不再匹配该全局技能；已 fork 的个人副本不受影响。 */
    @PostMapping("/{name}/enabled")
    public ApiResponse<Void> setEnabled(@PathVariable String name, @RequestBody SetEnabledRequest request) {
        adminService.setEnabled(AuthContext.operator(), name, request.enabled());
        return ApiResponse.ok();
    }

    @DeleteMapping("/{name}")
    public ApiResponse<Void> delete(@PathVariable String name,
                                    @RequestParam(name = "confirm", required = false, defaultValue = "false") boolean confirm) {
        adminService.delete(AuthContext.operator(), name, confirm);
        return ApiResponse.ok();
    }
}

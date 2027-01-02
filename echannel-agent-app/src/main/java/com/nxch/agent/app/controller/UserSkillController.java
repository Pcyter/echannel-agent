package com.nxch.agent.app.controller;

import com.nxch.agent.app.dto.SkillDtos.ForkView;
import com.nxch.agent.app.dto.SkillDtos.SetEnabledRequest;
import com.nxch.agent.app.dto.SkillDtos.SkillDetailView;
import com.nxch.agent.app.dto.SkillDtos.SkillSummaryView;
import com.nxch.agent.app.dto.SkillDtos.UploadView;
import com.nxch.agent.app.service.UserSkillService;
import com.nxch.agent.app.service.UserSkillService.SkillNameConflictException;
import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.common.trace.TraceContext;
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
 * 用户技能接口（任务 4.1，{@code /api/v1/skills}）：对话内安装与管理的 REST 入口。
 * 身份只取 {@link TraceContext}（网关注入的 X-User-Id），缺失返回 401 且零写入；
 * 上传走 multipart（字段 {@code file}，可选 {@code overwrite}）。
 */
@RestController
@RequestMapping("/api/v1/skills")
@RequiredArgsConstructor
public class UserSkillController {

    private final UserSkillService skillService;

    /** 上传技能包（.md 或 .zip）；同名 409 携带现有版本摘要，带 overwrite=true 原子覆盖。 */
    @PostMapping("/uploads")
    public ResponseEntity<ApiResponse<UploadView>> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(name = "overwrite", required = false, defaultValue = "false") boolean overwrite) throws IOException {
        String userId = currentUserId();
        try {
            SkillSummaryView summary = SkillSummaryView.from(
                    skillService.upload(userId, file.getOriginalFilename(), file.getBytes(), overwrite));
            return ResponseEntity.ok(ApiResponse.ok(new UploadView(
                    summary.name(), summary.description(), overwrite, summary.source())));
        } catch (SkillNameConflictException e) {
            SkillSummaryView existing = SkillSummaryView.from(e.existing);
            return ResponseEntity.status(409).body(ApiResponse.fail(409,
                    "同名技能已存在：" + existing.name() + "（" + existing.description() + "），确认覆盖请带 overwrite=true"));
        }
    }

    /** 生效视图列表：个人 + 全局，同名个人覆盖。 */
    @GetMapping
    public ApiResponse<List<SkillSummaryView>> list() {
        String userId = currentUserId();
        return ApiResponse.ok(skillService.listEffective(userId).stream()
                .map(SkillSummaryView::from).toList());
    }

    /** 详情（source 可选 personal/global/effective）。 */
    @GetMapping("/{name}")
    public ApiResponse<SkillDetailView> detail(
            @PathVariable String name,
            @RequestParam(name = "source", required = false) String source) {
        String userId = currentUserId();
        return ApiResponse.ok(SkillDetailView.from(skillService.detail(userId, name, source)));
    }

    /** fork 全局技能为个人副本。 */
    @PostMapping("/{name}/fork")
    public ApiResponse<ForkView> fork(@PathVariable String name) {
        String userId = currentUserId();
        SkillSummaryView summary = SkillSummaryView.from(skillService.fork(userId, name));
        return ApiResponse.ok(new ForkView(summary.name(), "已 fork 为个人技能：" + summary.name()));
    }

    /** 启停个人技能。 */
    @PostMapping("/{name}/enabled")
    public ApiResponse<Void> setEnabled(@PathVariable String name, @RequestBody SetEnabledRequest request) {
        String userId = currentUserId();
        skillService.setEnabled(userId, name, request.enabled());
        return ApiResponse.ok();
    }

    /** 删除个人技能（需 confirm=true；移入回收站可恢复）。 */
    @DeleteMapping("/{name}")
    public ApiResponse<Void> delete(@PathVariable String name,
                                    @RequestParam(name = "confirm", required = false, defaultValue = "false") boolean confirm) {
        String userId = currentUserId();
        skillService.delete(userId, name, confirm);
        return ApiResponse.ok();
    }

    private static String currentUserId() {
        String userId = TraceContext.userIdOr(null);
        if (userId == null || userId.isBlank() || "anonymous".equals(userId)) {
            throw new com.nxch.agent.common.auth.AuthDeniedException(1013, "请先登录");
        }
        return userId;
    }
}

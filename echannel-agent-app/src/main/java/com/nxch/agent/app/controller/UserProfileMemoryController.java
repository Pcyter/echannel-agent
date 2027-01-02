package com.nxch.agent.app.controller;

import com.nxch.agent.app.dto.UserProfileMemoryDtos.FactView;
import com.nxch.agent.app.dto.UserProfileMemoryDtos.SnapshotView;
import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.runtime.profile.ProfileMemoryService;
import com.nxch.agent.runtime.profile.ProfileMemoryStorageException;
import com.nxch.agent.runtime.profile.ProfileMemoryValidationException;
import com.nxch.agent.runtime.profile.ProfileUserKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 当前用户长期画像查询与管理接口。
 *
 * <p>身份只取 {@link TraceContext}（由网关注入的 X-User-Id 经过滤器写入），
 * 不接受请求参数或请求体中的目标 userId。GET 与 DELETE 成功后返回同一快照结构，
 * 删除必须明确指定有效字段或 {@code all=true}，避免误清空。</p>
 */
@RestController
@RequestMapping("/api/v1/profile/memory")
@Slf4j
@RequiredArgsConstructor
public class UserProfileMemoryController {

    private final ObjectProvider<ProfileMemoryService> profileMemoryProvider;

    @GetMapping
    public ApiResponse<SnapshotView> get() {
        ProfileMemoryService service = profileMemoryProvider.getIfAvailable();
        String userId = currentUserId();
        if (service == null) {
            return ApiResponse.ok(disabledSnapshot(userId));
        }
        return ApiResponse.ok(toView(service.snapshot(userId)));
    }

    /**
     * DELETE /api/v1/profile/memory/{field}：删除当前用户的一个有效字段。
     * 成功返回删除后的最新快照；字段非法返回 400 且不执行删除。
     */
    @DeleteMapping("/{field}")
    public ResponseEntity<ApiResponse<SnapshotView>> deleteField(@PathVariable String field) {
        ProfileMemoryService service = profileMemoryProvider.getIfAvailable();
        String userId = currentUserId();
        if (service == null || !service.enabled()) {
            return disabledResponse(userId);
        }
        try {
            return ResponseEntity.ok(ApiResponse.ok(toView(service.deleteField(userId, field))));
        } catch (ProfileMemoryValidationException e) {
            return badRequest(e.getMessage());
        } catch (ProfileMemoryStorageException e) {
            return storageUnavailable();
        }
    }

    /**
     * DELETE /api/v1/profile/memory?all=true：清空当前用户全部画像。
     * 未显式 all=true 时拒绝执行，绝不默认清空。
     */
    @DeleteMapping({"", "/"})
    public ResponseEntity<ApiResponse<SnapshotView>> deleteAll(
            @RequestParam(name = "all", required = false) Boolean all,
            @RequestParam(name = "field", required = false) String ignoredField) {
        ProfileMemoryService service = profileMemoryProvider.getIfAvailable();
        String userId = currentUserId();
        if (ignoredField != null && !ignoredField.isBlank()) {
            return badRequest("请在路径中指定要删除的字段，或使用 all=true 清空全部");
        }
        if (!Boolean.TRUE.equals(all)) {
            return badRequest("删除长期记忆必须指定有效字段，或显式传入 all=true 清空全部");
        }
        if (service == null || !service.enabled()) {
            return disabledResponse(userId);
        }
        try {
            return ResponseEntity.ok(ApiResponse.ok(toView(service.clearAll(userId))));
        } catch (ProfileMemoryStorageException e) {
            return storageUnavailable();
        }
    }

    private static String currentUserId() {
        return ProfileUserKeys.normalize(TraceContext.userId().orElse(ProfileUserKeys.ANONYMOUS));
    }

    private static SnapshotView toView(ProfileMemoryService.Snapshot snapshot) {
        return new SnapshotView(snapshot.enabled(), snapshot.anonymous(),
                snapshot.facts().stream()
                        .map(fact -> new FactView(fact.field(), fact.label(), fact.value(), fact.updatedAt()))
                        .toList(),
                snapshot.updatedAt());
    }

    private static SnapshotView disabledSnapshot(String userId) {
        return new SnapshotView(false, ProfileUserKeys.isAnonymous(userId), List.of(), null);
    }

    private static ResponseEntity<ApiResponse<SnapshotView>> disabledResponse(String userId) {
        return ResponseEntity.ok(ApiResponse.ok(disabledSnapshot(userId)));
    }

    private static ResponseEntity<ApiResponse<SnapshotView>> badRequest(String message) {
        return ResponseEntity.badRequest().body(ApiResponse.fail(400, message));
    }

    private static ResponseEntity<ApiResponse<SnapshotView>> storageUnavailable() {
        log.warn("profile.memory.rest result=storage_unavailable traceId={}", TraceContext.traceIdOr("-"));
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.fail(503, "长期记忆暂时无法更新，请稍后重试；你的对话不受影响"));
    }
}

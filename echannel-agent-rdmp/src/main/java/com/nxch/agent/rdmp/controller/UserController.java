package com.nxch.agent.rdmp.controller;

import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.common.auth.RequireRole;
import com.nxch.agent.rdmp.dto.AuthDtos.UserSummary;
import com.nxch.agent.rdmp.dto.UserDtos.CreateUserRequest;
import com.nxch.agent.rdmp.dto.UserDtos.ResetPasswordRequest;
import com.nxch.agent.rdmp.dto.UserDtos.UpdateUserRequest;
import com.nxch.agent.rdmp.dto.UserDtos.UserStatusRequest;
import com.nxch.agent.rdmp.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 管理员用户管理接口（前缀 {@code /api/v1/users}，仅 ADMIN）。 */
@RestController
@RequestMapping("/api/v1/users")
@RequireRole("ADMIN")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @GetMapping
    public ApiResponse<PageResult<UserSummary>> page(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String role,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(userService.page(keyword, status, role, page, size));
    }

    @PostMapping
    public ApiResponse<UserSummary> create(@Valid @RequestBody CreateUserRequest request) {
        return ApiResponse.ok(userService.create(request));
    }

    @PutMapping("/{id}")
    public ApiResponse<UserSummary> update(@PathVariable long id, @Valid @RequestBody UpdateUserRequest request) {
        return ApiResponse.ok(userService.update(id, request));
    }

    @PutMapping("/{id}/status")
    public ApiResponse<UserSummary> setStatus(@PathVariable long id, @Valid @RequestBody UserStatusRequest request) {
        return ApiResponse.ok(userService.setStatus(id, request));
    }

    @PostMapping("/{id}/reset-password")
    public ApiResponse<Void> resetPassword(@PathVariable long id,
                                           @Valid @RequestBody ResetPasswordRequest request) {
        userService.resetPassword(id, request);
        return ApiResponse.ok();
    }
}

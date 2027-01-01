package com.nxch.agent.rdmp.dto;

import jakarta.validation.constraints.NotBlank;

import java.time.LocalDateTime;

/** 登录与会话相关 DTO（add-rdmp-user-auth）。 */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank(message = "登录名不能为空") String username,
            @NotBlank(message = "密码不能为空") String password) {
    }

    public record UserSummary(
            Long id,
            String username,
            String displayName,
            String role,
            Integer status,
            boolean mustChangePassword,
            Integer version,
            LocalDateTime lastLoginAt,
            LocalDateTime createdAt) {
    }

    public record LoginResponse(
            String token,
            String tokenType,
            LocalDateTime expiresAt,
            UserSummary user) {
    }

    public record ChangePasswordRequest(
            @NotBlank(message = "原密码不能为空") String oldPassword,
            @NotBlank(message = "新密码不能为空") String newPassword) {
    }
}

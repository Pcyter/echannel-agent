package com.nxch.agent.rdmp.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** 管理员用户管理 DTO（add-rdmp-user-auth）。 */
public final class UserDtos {

    private UserDtos() {
    }

    public record CreateUserRequest(
            @NotBlank(message = "登录名不能为空") String username,
            @NotBlank(message = "显示名不能为空") String displayName,
            @NotBlank(message = "角色不能为空") String role,
            @NotBlank(message = "初始密码不能为空") String password) {
    }

    public record UpdateUserRequest(
            @NotNull(message = "版本不能为空") Integer version,
            @NotBlank(message = "显示名不能为空") String displayName,
            @NotBlank(message = "角色不能为空") String role,
            @NotNull(message = "状态不能为空") Integer status) {
    }

    public record ResetPasswordRequest(
            @NotBlank(message = "新密码不能为空") String password) {
    }

    public record UserStatusRequest(
            @NotNull(message = "版本不能为空") Integer version,
            @NotNull(message = "状态不能为空") Integer status) {
    }
}

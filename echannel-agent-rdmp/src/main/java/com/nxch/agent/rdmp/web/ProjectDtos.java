package com.nxch.agent.rdmp.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 项目接口 DTO（U01-U04）。校验口径见 api-contract.md。
 */
public final class ProjectDtos {

    private ProjectDtos() {
    }

    public record CreateProjectRequest(
            @NotBlank(message = "项目编码不能为空")
            @Pattern(regexp = "^[A-Z0-9_-]{1,32}$", message = "项目编码须为大写字母/数字/中划线/下划线，长度≤32")
            String projectCode,
            @NotBlank(message = "项目名称不能为空")
            @Size(max = 128, message = "项目名称长度≤128")
            String name,
            @Size(max = 512, message = "描述长度≤512")
            String description,
            @Size(max = 64, message = "负责人长度≤64")
            String owner) {
    }

    public record ProjectView(
            Long id,
            String projectCode,
            String name,
            String description,
            String owner,
            Integer status,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }

    public record ProjectDetail(
            Long id,
            String projectCode,
            String name,
            String description,
            String owner,
            Integer status,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            Map<String, Long> statusCounts) {
    }
}

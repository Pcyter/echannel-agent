package com.nxch.agent.app.rdmp;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * RDMP 上游 REST 契约的镜像 DTO（app 侧，不编译依赖 rdmp 模块）。
 * 字段与 rdmp RequirementDtos / ApiResponse 一一对应。
 */
public final class RdmpDtos {

    private RdmpDtos() {
    }

    /** 统一响应体 {code,message,data,traceId}。 */
    public record ApiResponse<T>(int code, String message, T data, String traceId) {
    }

    public record PageResult<T>(long total, int page, int size, List<T> records) {
    }

    public record CreateRequirementRequest(
            Long projectId,
            String title,
            String description,
            String type,
            String priority,
            String owner,
            String reviewer,
            LocalDate expectDate) {
    }

    public record UpdateRequirementRequest(
            Integer version,
            String title,
            String description,
            String type,
            String priority,
            String owner,
            String reviewer,
            LocalDate expectDate) {
    }

    public record TransitionRequest(String action, String remark, Integer version) {
    }

    public record RequirementView(
            Long id,
            String reqCode,
            Long projectId,
            String title,
            String description,
            String type,
            String priority,
            String status,
            String owner,
            String reporter,
            String reviewer,
            LocalDate expectDate,
            LocalDate acceptDate,
            Integer version,
            String createdBy,
            String updatedBy,
            String createdAt,
            String updatedAt) {
    }

    public record LabelColor(String code, String label, String color) {
    }

    public record RequirementDetail(
            RequirementView requirement,
            LabelColor type,
            LabelColor priority,
            LabelColor status) {
    }

    public record CreateProjectRequest(
            String projectCode,
            String name,
            String description,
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

package com.nxch.agent.rdmp.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 需求接口 DTO（U05 起）。reporter 不收请求体（BR-08：取 X-User-Id）。
 */
public final class RequirementDtos {

    private RequirementDtos() {
    }

    public record CreateRequirementRequest(
            @NotNull(message = "projectId 不能为空")
            Long projectId,
            @NotBlank(message = "标题不能为空")
            @Size(max = 200, message = "标题长度≤200")
            String title,
            @Size(max = 65535)
            String description,
            @Size(max = 32, message = "类型编码长度≤32")
            String type,
            @Size(max = 16, message = "优先级编码长度≤16")
            String priority,
            @Size(max = 64, message = "负责人长度≤64")
            String owner,
            @Size(max = 64, message = "审批人长度≤64")
            String reviewer,
            LocalDate expectDate) {
    }

    public record UpdateRequirementRequest(
            @NotNull(message = "version 不能为空")
            Integer version,
            @Size(max = 200, message = "标题长度≤200")
            String title,
            String description,
            @Size(max = 32, message = "类型编码长度≤32")
            String type,
            @Size(max = 16, message = "优先级编码长度≤16")
            String priority,
            @Size(max = 64, message = "负责人长度≤64")
            String owner,
            @Size(max = 64, message = "审批人长度≤64")
            String reviewer,
            LocalDate expectDate) {
    }

    public record TransitionRequest(
            @NotBlank(message = "action 不能为空")
            String action,
            @Size(max = 512, message = "备注长度≤512")
            String remark,
            @NotNull(message = "version 不能为空")
            Integer version) {
    }

    public record PageResult<T>(long total, int page, int size, java.util.List<T> records) {
    }

    /** B04：code + 字典 label/color（停用/缺失回退 code，BR-14）。 */
    public record RequirementDetail(
            RequirementView requirement,
            LabelColor type, LabelColor priority, LabelColor status) {

        public record LabelColor(String code, String label, String color) {
        }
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
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {

        public static RequirementView from(com.nxch.agent.rdmp.entity.ReqRequirement r) {
            return new RequirementView(r.getId(), r.getReqCode(), r.getProjectId(), r.getTitle(),
                    r.getDescription(), r.getType(), r.getPriority(), r.getStatus(),
                    r.getOwner(), r.getReporter(), r.getReviewer(), r.getExpectDate(), r.getAcceptDate(),
                    r.getVersion(), r.getCreatedBy(), r.getUpdatedBy(),
                    r.getCreatedAt(), r.getUpdatedAt());
        }
    }
}

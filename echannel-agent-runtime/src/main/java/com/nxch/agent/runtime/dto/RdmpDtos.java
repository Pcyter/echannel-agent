package com.nxch.agent.runtime.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * RDMP 上游 REST 契约的镜像 DTO（app 侧，不编译依赖 rdmp 模块）。
 * 信封与分页统一用 {@code com.nxch.agent.common.api} 的实现，本类只保留业务报文字段。
 */
public final class RdmpDtos {

    private RdmpDtos() {
    }

    public record CreateRequirementRequest(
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
    }

    public record LabelColor(String code, String label, String color) {
    }

    public record RequirementDetail(
            RequirementView requirement,
            LabelColor type,
            LabelColor priority,
            LabelColor status) {
    }
}

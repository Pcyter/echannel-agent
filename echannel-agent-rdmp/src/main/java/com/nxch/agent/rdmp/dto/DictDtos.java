package com.nxch.agent.rdmp.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * 字典接口的交互类型（原内嵌于 DictController，本次归位到 dto 包）。
 * 实体到视图的转换在 {@code rdmp.service.ViewMapper}。
 */
public final class DictDtos {

    private DictDtos() {
    }

    public record DictTypeView(Long id, String dictType, String name, String remark) {
    }

    public record DictItemView(Long id, String dictType, String itemCode, String itemLabel, Integer sort,
                               String color, Integer status, Integer version, String remark,
                               String createdBy, String updatedBy, LocalDateTime createdAt, LocalDateTime updatedAt) {
    }

    public record CreateItemRequest(
            @NotBlank @Size(max = 64) String dictType,
            @NotBlank
            @Pattern(regexp = "^[A-Za-z0-9_-]{1,32}$", message = "字典编码须为字母/数字/中划线/下划线，长度≤32")
            String itemCode,
            @NotBlank @Size(max = 128) String itemLabel,
            Integer sort,
            @Size(max = 32) String color,
            @Size(max = 512) String remark) {
    }

    /** 编辑：不含 itemCode——code 稳定不可改（BR-13/H04）。 */
    public record UpdateItemRequest(
            @NotNull Integer version,
            @Size(max = 128) String itemLabel,
            Integer sort,
            @Size(max = 32) String color,
            Integer status,
            @Size(max = 512) String remark) {
    }
}

package com.nxch.agent.rdmp.dto;

import java.time.LocalDateTime;

/**
 * 需求变更历史接口的交互类型（原内嵌于 HistoryController，本次归位到 dto 包）。
 * 实体到视图的转换在 {@code rdmp.service.ViewMapper}。
 */
public final class HistoryDtos {

    private HistoryDtos() {
    }

    public record HistoryView(Long id, String action, String field, String oldValue, String newValue,
                              String remark, String operator, LocalDateTime createdAt) {
    }
}

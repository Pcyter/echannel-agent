package com.nxch.agent.rdmp.controller;

import com.mybatisflex.core.query.QueryWrapper;
import com.nxch.agent.rdmp.entity.ReqHistory;
import com.nxch.agent.rdmp.mapper.ReqHistoryMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

import static com.nxch.agent.rdmp.entity.table.ReqHistoryTableDef.REQ_HISTORY;

/**
 * 变更历史查询（U11/E02，前缀 {@code /api/v1/requirements/{id}/history}）。
 *
 * <p>直查 {@link ReqHistoryMapper} 按时间倒序返回审计事实；口径（ADR-20261213-09）：
 * 不校验需求是否已删除，审计事实独立存在。只读，无新增日志。</p>
 */
@RestController
@RequestMapping("/api/v1/requirements/{id}/history")
public class HistoryController {

    private final ReqHistoryMapper historyMapper;

    public HistoryController(ReqHistoryMapper historyMapper) {
        this.historyMapper = historyMapper;
    }

    public record HistoryView(Long id, String action, String field, String oldValue, String newValue,
                              String remark, String operator, LocalDateTime createdAt) {
        static HistoryView from(ReqHistory h) {
            return new HistoryView(h.getId(), h.getAction(), h.getField(), h.getOldValue(), h.getNewValue(),
                    h.getRemark(), h.getOperator(), h.getCreatedAt());
        }
    }

    /**
     * U11 GET {@code /api/v1/requirements/{id}/history}：查询指定需求的全部变更历史（时间倒序）。
     * 只读，不校验需求是否删除；返回 {@code code=0} 与历史视图列表，无记录时为空数组。
     */
    @GetMapping
    public ApiResponse<List<HistoryView>> list(@PathVariable long id) {
        QueryWrapper qw = QueryWrapper.create()
                .where(REQ_HISTORY.REQUIREMENT_ID.eq(id))
                .orderBy(REQ_HISTORY.CREATED_AT.desc(), REQ_HISTORY.ID.desc());
        return ApiResponse.ok(historyMapper.selectListByQuery(qw).stream().map(HistoryView::from).toList());
    }
}

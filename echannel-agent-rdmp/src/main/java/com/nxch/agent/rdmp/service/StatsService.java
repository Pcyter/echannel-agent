package com.nxch.agent.rdmp.service;

import com.mybatisflex.core.query.QueryMethods;
import com.mybatisflex.core.query.QueryWrapper;
import com.nxch.agent.rdmp.mapper.ReqRequirementMapper;
import com.mybatisflex.core.row.Row;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.nxch.agent.rdmp.entity.table.ReqRequirementTableDef.REQ_REQUIREMENT;

/**
 * 状态统计（U12/F01，ADR-20261213-10）：全局 8 状态含 0 值。
 * 项目管理能力已下线，统计不再接受项目维度入参。
 */
@Service
public class StatsService {

    /** 需求状态全集（技术设计 §5.1），统计口径"含 0 值"。 */
    public static final List<String> REQ_STATUSES = List.of(
            "DRAFT", "REVIEWING", "SCHEDULED", "DEVELOPING", "ACCEPTED", "CLOSED", "REJECTED", "CANCELLED");

    private final ReqRequirementMapper requirementMapper;

    public StatsService(ReqRequirementMapper requirementMapper) {
        this.requirementMapper = requirementMapper;
    }

    public Map<String, Long> statusCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        REQ_STATUSES.forEach(s -> counts.put(s, 0L));
        QueryWrapper qw = QueryWrapper.create()
                .select(REQ_REQUIREMENT.STATUS, QueryMethods.count(REQ_REQUIREMENT.ID).as("cnt"))
                .groupBy(REQ_REQUIREMENT.STATUS);
        for (Row row : requirementMapper.selectRowsByQuery(qw)) {
            String status = row.getString("status");
            Object cnt = row.get("cnt");
            if (status != null && counts.containsKey(status)) {
                counts.put(status, ((Number) cnt).longValue());
            }
        }
        return counts;
    }
}

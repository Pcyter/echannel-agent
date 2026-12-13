package com.nxch.agent.rdmp.service;

import com.mybatisflex.core.query.QueryMethods;
import com.mybatisflex.core.query.QueryWrapper;
import com.nxch.agent.rdmp.mapper.ReqRequirementMapper;
import com.mybatisflex.core.row.Row;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.nxch.agent.rdmp.entity.table.ReqRequirementTableDef.REQ_REQUIREMENT;

/**
 * 状态统计（U12/F01，ADR-20261213-10）：8 状态含 0 值；projectId 为空时全局。
 * 与 U03（项目详情）同口径同实现。
 */
@Service
public class StatsService {

    private final ReqRequirementMapper requirementMapper;

    public StatsService(ReqRequirementMapper requirementMapper) {
        this.requirementMapper = requirementMapper;
    }

    public Map<String, Long> statusCounts(Long projectId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        ProjectService.REQ_STATUSES.forEach(s -> counts.put(s, 0L));
        QueryWrapper qw = QueryWrapper.create()
                .select(REQ_REQUIREMENT.STATUS, QueryMethods.count(REQ_REQUIREMENT.ID).as("cnt"));
        if (projectId != null) {
            qw.where(REQ_REQUIREMENT.PROJECT_ID.eq(projectId));
        }
        qw.groupBy(REQ_REQUIREMENT.STATUS);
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

package com.nxch.agent.rdmp.service;

import com.mybatisflex.core.query.QueryWrapper;
import com.nxch.agent.rdmp.entity.ReqProject;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.mapper.ReqProjectMapper;
import com.nxch.agent.rdmp.mapper.ReqRequirementMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.nxch.agent.rdmp.entity.table.ReqProjectTableDef.REQ_PROJECT;
import static com.nxch.agent.rdmp.entity.table.ReqRequirementTableDef.REQ_REQUIREMENT;

/**
 * 项目服务：A01 创建 / A02 列表 / A03 详情统计 / A04 归档冻结。
 */
@Service
public class ProjectService {

    /** 需求状态全集（技术设计 §5.1），统计口径"含 0 值"（A03）。 */
    public static final List<String> REQ_STATUSES = List.of(
            "DRAFT", "REVIEWING", "SCHEDULED", "DEVELOPING", "ACCEPTED", "CLOSED", "REJECTED", "CANCELLED");

    private final ReqProjectMapper projectMapper;
    private final ReqRequirementMapper requirementMapper;

    public ProjectService(ReqProjectMapper projectMapper, ReqRequirementMapper requirementMapper) {
        this.projectMapper = projectMapper;
        this.requirementMapper = requirementMapper;
    }

    public ReqProject create(String projectCode, String name, String description, String owner) {
        QueryWrapper dup = QueryWrapper.create().where(REQ_PROJECT.PROJECT_CODE.eq(projectCode));
        if (projectMapper.selectCountByQuery(dup) > 0) {
            throw new BizException(1004, "项目编码重复");
        }
        ReqProject p = new ReqProject();
        p.setProjectCode(projectCode);
        p.setName(name);
        p.setDescription(description);
        p.setOwner(owner);
        p.setStatus(1);
        projectMapper.insert(p);
        return p;
    }

    public List<ReqProject> list() {
        QueryWrapper qw = QueryWrapper.create().orderBy(REQ_PROJECT.ID.desc());
        return projectMapper.selectListByQuery(qw);
    }

    public ReqProject get(long id) {
        ReqProject p = projectMapper.selectOneById(id);
        if (p == null) {
            throw new BizException(1001, "项目不存在");
        }
        return p;
    }

    /** 各状态需求数（deleted=0 由逻辑删除自动过滤），8 状态全键含 0 值。 */
    public Map<String, Long> statusCounts(long projectId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        REQ_STATUSES.forEach(s -> counts.put(s, 0L));
        QueryWrapper qw = QueryWrapper.create()
                .select(REQ_REQUIREMENT.STATUS, com.mybatisflex.core.query.QueryMethods.count(REQ_REQUIREMENT.ID).as("cnt"))
                .where(REQ_REQUIREMENT.PROJECT_ID.eq(projectId))
                .groupBy(REQ_REQUIREMENT.STATUS);
        for (com.mybatisflex.core.row.Row row : requirementMapper.selectRowsByQuery(qw)) {
            String status = row.getString("status");
            Object cnt = row.get("cnt");
            if (status != null && counts.containsKey(status)) {
                counts.put(status, ((Number) cnt).longValue());
            }
        }
        return counts;
    }

    /** 归档（冻结）：status=0，幂等（重复归档仍成功）。 */
    public ReqProject archive(long id) {
        ReqProject p = get(id);
        p.setStatus(0);
        projectMapper.update(p);
        return p;
    }

}

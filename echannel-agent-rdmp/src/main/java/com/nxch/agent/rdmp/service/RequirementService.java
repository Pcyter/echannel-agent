package com.nxch.agent.rdmp.service;

import com.mybatisflex.core.query.QueryWrapper;
import com.nxch.agent.rdmp.entity.ReqHistory;
import com.nxch.agent.rdmp.entity.ReqProject;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.entity.SysDictItem;
import com.nxch.agent.rdmp.mapper.ReqHistoryMapper;
import com.nxch.agent.rdmp.mapper.ReqProjectMapper;
import com.nxch.agent.rdmp.mapper.ReqRequirementMapper;
import com.nxch.agent.rdmp.mapper.SysDictItemMapper;
import com.nxch.agent.rdmp.trace.TraceContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

import static com.nxch.agent.rdmp.entity.table.ReqProjectTableDef.REQ_PROJECT;
import static com.nxch.agent.rdmp.entity.table.SysDictItemTableDef.SYS_DICT_ITEM;

/**
 * 需求服务：B01 创建（DRAFT + 当日编号 + CREATE 留痕）。
 * 编辑/分页/详情（B02-B04）随 BE-05 扩展。
 */
@Service
public class RequirementService {

    private final ReqProjectMapper projectMapper;
    private final ReqRequirementMapper requirementMapper;
    private final ReqHistoryMapper historyMapper;
    private final SysDictItemMapper dictItemMapper;
    private final CodeSeqGenerator codeSeqGenerator;

    public RequirementService(ReqProjectMapper projectMapper, ReqRequirementMapper requirementMapper,
                              ReqHistoryMapper historyMapper, SysDictItemMapper dictItemMapper,
                              CodeSeqGenerator codeSeqGenerator) {
        this.projectMapper = projectMapper;
        this.requirementMapper = requirementMapper;
        this.historyMapper = historyMapper;
        this.dictItemMapper = dictItemMapper;
        this.codeSeqGenerator = codeSeqGenerator;
    }

    @Transactional
    public ReqRequirement create(Long projectId, String title, String description,
                                 String type, String priority, String owner, String reviewer,
                                 LocalDate expectDate) {
        // 项目存在且启用
        ReqProject project = projectMapper.selectOneById(projectId);
        if (project == null) {
            throw new BizException(1001, "项目不存在");
        }
        if (project.getStatus() == null || project.getStatus() != 1) {
            throw new BizException(1003, "项目已归档，不可新建需求");
        }

        // 字典 code 校验（B01）
        String typeCode = type == null || type.isBlank() ? "FEATURE" : type;
        String priorityCode = priority == null || priority.isBlank() ? "P2" : priority;
        ensureDictCode("REQ_TYPE", typeCode);
        ensureDictCode("REQ_PRIORITY", priorityCode);

        // 取号 + 冲突重试（BR-11 跳号可接受）
        DuplicateKeyException last = null;
        for (int i = 0; i < 3; i++) {
            String reqCode = codeSeqGenerator.nextReqCode();
            ReqRequirement r = new ReqRequirement();
            r.setReqCode(reqCode);
            r.setProjectId(projectId);
            r.setTitle(title);
            r.setDescription(description);
            r.setType(typeCode);
            r.setPriority(priorityCode);
            r.setStatus("DRAFT");
            r.setOwner(owner);
            r.setReporter(operator());
            r.setReviewer(reviewer);
            r.setExpectDate(expectDate);
            r.setVersion(1);
            r.setCreatedBy(operator());
            r.setUpdatedBy(operator());
            try {
                requirementMapper.insert(r);
                writeCreateHistory(r.getId());
                return r;
            } catch (DuplicateKeyException e) {
                last = e;
            }
        }
        throw new IllegalStateException("编号生成冲突重试耗尽", last);
    }

    /** CREATE 留痕：只记 action + operator（字段级 diff 从 UPDATE 开始，E01）。 */
    private void writeCreateHistory(Long requirementId) {
        ReqHistory h = new ReqHistory();
        h.setRequirementId(requirementId);
        h.setAction("CREATE");
        h.setOperator(operator());
        historyMapper.insert(h);
    }

    private void ensureDictCode(String dictType, String code) {
        QueryWrapper qw = QueryWrapper.create()
                .where(SYS_DICT_ITEM.DICT_TYPE.eq(dictType))
                .and(SYS_DICT_ITEM.ITEM_CODE.eq(code))
                .and(SYS_DICT_ITEM.STATUS.eq(1));
        if (dictItemMapper.selectCountByQuery(qw) == 0) {
            throw new BizException(1006, "非法字典编码: " + dictType + "." + code);
        }
    }

    private static String operator() {
        return TraceContext.userIdOr("anonymous");
    }
}

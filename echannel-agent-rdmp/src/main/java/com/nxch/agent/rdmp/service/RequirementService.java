package com.nxch.agent.rdmp.service;

import com.mybatisflex.core.paginate.Page;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.nxch.agent.rdmp.entity.table.ReqProjectTableDef.REQ_PROJECT;
import static com.nxch.agent.rdmp.entity.table.ReqRequirementTableDef.REQ_REQUIREMENT;
import static com.nxch.agent.rdmp.entity.table.SysDictItemTableDef.SYS_DICT_ITEM;

/**
 * 需求服务：B01 创建 / B02 编辑（diff+乐观锁）/ B03 分页 / B04 详情（字典翻译）。
 */
@Service
public class RequirementService {

    /** 终态：禁编辑（1007）与流转（1002）。 */
    private static final List<String> TERMINAL_STATUSES = List.of("CLOSED", "CANCELLED");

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

    /** B03 分页过滤：projectId/status/priority/type eq + title like，id 倒序，size 钳制 ≤100。 */
    public Page<ReqRequirement> page(Long projectId, String status, String priority, String type,
                                     String keyword, int page, int size) {
        int p = Math.max(page, 1);
        int s = size <= 0 ? 20 : Math.min(size, 100);
        QueryWrapper qw = QueryWrapper.create();
        if (projectId != null) qw.and(REQ_REQUIREMENT.PROJECT_ID.eq(projectId));
        if (notBlank(status)) qw.and(REQ_REQUIREMENT.STATUS.eq(status));
        if (notBlank(priority)) qw.and(REQ_REQUIREMENT.PRIORITY.eq(priority));
        if (notBlank(type)) qw.and(REQ_REQUIREMENT.TYPE.eq(type));
        if (notBlank(keyword)) qw.and(REQ_REQUIREMENT.TITLE.like(keyword));
        qw.orderBy(REQ_REQUIREMENT.ID.desc());
        return requirementMapper.paginate(p, s, qw);
    }

    /** B04 详情。 */
    public ReqRequirement get(long id) {
        ReqRequirement r = requirementMapper.selectOneById(id);
        if (r == null) {
            throw new BizException(1001, "需求不存在");
        }
        return r;
    }

    /** B04 字典翻译：(code → label/color)，按类型一次查询。停用/缺失项回退 code 本身（BR-14）。 */
    public Map<String, SysDictItem> dictMap(String dictType) {
        QueryWrapper qw = QueryWrapper.create().where(SYS_DICT_ITEM.DICT_TYPE.eq(dictType));
        Map<String, SysDictItem> map = new HashMap<>();
        for (SysDictItem item : dictItemMapper.selectListByQuery(qw)) {
            map.put(item.getItemCode(), item);
        }
        return map;
    }

    /** B02 编辑：字段级 diff 历史 + 乐观锁（version 注解自动 WHERE version=?，0 行 1005）+ 终态 1007。 */
    @Transactional
    public ReqRequirement update(long id, Integer version, String title, String description,
                                 String type, String priority, String owner, String reviewer,
                                 LocalDate expectDate) {
        ReqRequirement r = get(id);
        if (TERMINAL_STATUSES.contains(r.getStatus())) {
            throw new BizException(1007, "终态需求禁止编辑");
        }
        if (version == null || !version.equals(r.getVersion())) {
            throw new BizException(1005, "数据已被他人修改，请刷新");
        }
        // 字典 code 校验（变更时）
        if (notBlank(type) && !Objects.equals(type, r.getType())) ensureDictCode("REQ_TYPE", type);
        if (notBlank(priority) && !Objects.equals(priority, r.getPriority())) ensureDictCode("REQ_PRIORITY", priority);

        // 字段级 diff 白名单（reporter/status 不可经编辑通道变更）
        boolean changed = false;
        changed |= diffHistory(r.getId(), "title", r.getTitle(), title == null ? r.getTitle() : title);
        if (title != null) r.setTitle(title);
        String newDesc = description == null ? r.getDescription() : description;
        changed |= diffHistory(r.getId(), "description", r.getDescription(), newDesc);
        r.setDescription(newDesc);
        String newType = notBlank(type) ? type : r.getType();
        changed |= diffHistory(r.getId(), "type", r.getType(), newType);
        r.setType(newType);
        String newPriority = notBlank(priority) ? priority : r.getPriority();
        changed |= diffHistory(r.getId(), "priority", r.getPriority(), newPriority);
        r.setPriority(newPriority);
        String newOwner = owner == null ? r.getOwner() : owner;
        changed |= diffHistory(r.getId(), "owner", r.getOwner(), newOwner);
        r.setOwner(newOwner);
        String newReviewer = reviewer == null ? r.getReviewer() : reviewer;
        changed |= diffHistory(r.getId(), "reviewer", r.getReviewer(), newReviewer);
        r.setReviewer(newReviewer);
        LocalDate newExpect = expectDate == null ? r.getExpectDate() : expectDate;
        changed |= diffHistory(r.getId(), "expectDate", str(r.getExpectDate()), str(newExpect));
        r.setExpectDate(newExpect);

        if (changed) {
            r.setUpdatedBy(operator());
            int rows = requirementMapper.update(r); // @Column(version=true) 自动乐观锁
            if (rows == 0) {
                throw new BizException(1005, "数据已被他人修改，请刷新");
            }
        }
        return get(id);
    }

    /** 有变化才写一条 UPDATE 历史；返回是否发生变化。 */
    private boolean diffHistory(long requirementId, String field, String oldVal, String newVal) {
        if (Objects.equals(oldVal == null ? null : oldVal, newVal == null ? null : newVal)) {
            return false;
        }
        ReqHistory h = new ReqHistory();
        h.setRequirementId(requirementId);
        h.setAction("UPDATE");
        h.setField(field);
        h.setOldValue(oldVal);
        h.setNewValue(newVal);
        h.setOperator(operator());
        historyMapper.insert(h);
        return true;
    }

    private static String str(LocalDate d) {
        return d == null ? null : d.toString();
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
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

package com.nxch.agent.rdmp.service;

import com.mybatisflex.core.query.QueryWrapper;
import com.nxch.agent.rdmp.entity.ReqComment;
import com.nxch.agent.rdmp.entity.ReqHistory;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.mapper.ReqCommentMapper;
import com.nxch.agent.rdmp.mapper.ReqHistoryMapper;
import com.nxch.agent.rdmp.mapper.ReqRequirementMapper;
import com.nxch.agent.rdmp.trace.TraceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.nxch.agent.rdmp.entity.table.ReqCommentTableDef.REQ_COMMENT;
import static com.nxch.agent.rdmp.entity.table.ReqRequirementTableDef.REQ_REQUIREMENT;

/**
 * 评论服务：D01 发表 / D02 列表。
 * 口径（ADR-20261213-08）：只校验需求存在；终态/归档项目均可评论；内容原样存储（BR-10）。
 */
@Service
public class CommentService {

    private final ReqCommentMapper commentMapper;
    private final ReqRequirementMapper requirementMapper;
    private final ReqHistoryMapper historyMapper;

    public CommentService(ReqCommentMapper commentMapper, ReqRequirementMapper requirementMapper,
                          ReqHistoryMapper historyMapper) {
        this.commentMapper = commentMapper;
        this.requirementMapper = requirementMapper;
        this.historyMapper = historyMapper;
    }

    @Transactional
    public ReqComment create(long requirementId, String content) {
        ReqRequirement r = requirementMapper.selectOneById(requirementId);
        if (r == null) {
            throw new BizException(1001, "需求不存在");
        }
        ReqComment c = new ReqComment();
        c.setRequirementId(requirementId);
        c.setContent(content);
        c.setAuthor(operator());
        commentMapper.insert(c);

        ReqHistory h = new ReqHistory();
        h.setRequirementId(requirementId);
        h.setAction("COMMENT");
        h.setOperator(operator());
        historyMapper.insert(h);
        return commentMapper.selectOneById(c.getId());
    }

    public List<ReqComment> list(long requirementId) {
        QueryWrapper qw = QueryWrapper.create()
                .where(REQ_COMMENT.REQUIREMENT_ID.eq(requirementId))
                .orderBy(REQ_COMMENT.CREATED_AT.asc(), REQ_COMMENT.ID.asc());
        return commentMapper.selectListByQuery(qw);
    }

    private static String operator() {
        return TraceContext.userIdOr("anonymous");
    }
}
